package io.framework.api.security;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermission;
import java.util.EnumSet;
import java.util.Properties;

/**
 * Framework 内置服务凭据文件的唯一格式定义。
 *
 * <p>文件只在部署数据目录中流转，不进入项目配置、日志或接口响应。
 */
public final class FrameworkServiceCredentialFile {
    public static final int SCHEMA_VERSION = 1;
    private static final String KEY_SCHEMA_VERSION = "schemaVersion";
    private static final String KEY_CLIENT_ID = "clientId";
    private static final String KEY_CLIENT_SECRET = "clientSecret";

    private FrameworkServiceCredentialFile() {}

    public static Credential read(Path path) {
        if (path == null || !path.isAbsolute())
            throw new IllegalArgumentException(
                    "Framework service credential path must be absolute");
        rejectBroadPermissions(path);
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            properties.load(reader);
        } catch (IOException exception) {
            throw new IllegalStateException(
                    "Cannot read Framework service credential file", exception);
        }
        String version = required(properties, KEY_SCHEMA_VERSION);
        if (!Integer.toString(SCHEMA_VERSION).equals(version))
            throw new IllegalStateException(
                    "Unsupported Framework service credential schema version");
        return new Credential(
                required(properties, KEY_CLIENT_ID), required(properties, KEY_CLIENT_SECRET));
    }

    public static void writeNew(Path path, Credential credential) {
        if (path == null || !path.isAbsolute())
            throw new IllegalArgumentException(
                    "Framework service credential path must be absolute");
        if (credential == null)
            throw new IllegalArgumentException("Framework service credential is required");
        Path parent = path.getParent();
        if (parent == null)
            throw new IllegalArgumentException(
                    "Framework service credential parent directory is required");
        try {
            Files.createDirectories(parent);
            if (Files.exists(path))
                throw new IllegalStateException("Framework service credential file already exists");
            Path temporary = Files.createTempFile(parent, ".framework-service-", ".tmp");
            try {
                Files.setPosixFilePermissions(
                        temporary,
                        EnumSet.of(
                                PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE));
                String content =
                        KEY_SCHEMA_VERSION
                                + "="
                                + SCHEMA_VERSION
                                + "\n"
                                + KEY_CLIENT_ID
                                + "="
                                + credential.clientId()
                                + "\n"
                                + KEY_CLIENT_SECRET
                                + "="
                                + credential.clientSecret()
                                + "\n";
                Files.writeString(
                        temporary,
                        content,
                        StandardCharsets.UTF_8,
                        StandardOpenOption.TRUNCATE_EXISTING);
                Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE);
            } finally {
                Files.deleteIfExists(temporary);
            }
        } catch (IOException exception) {
            throw new IllegalStateException(
                    "Cannot create Framework service credential file", exception);
        }
    }

    private static void rejectBroadPermissions(Path path) {
        try {
            var permissions = Files.getPosixFilePermissions(path);
            if (permissions.stream()
                    .anyMatch(
                            permission ->
                                    switch (permission) {
                                        case GROUP_READ,
                                                        GROUP_WRITE,
                                                        GROUP_EXECUTE,
                                                        OTHERS_READ,
                                                        OTHERS_WRITE,
                                                        OTHERS_EXECUTE ->
                                                true;
                                        default -> false;
                                    })) {
                throw new IllegalStateException(
                        "Framework service credential file must be readable only by its owner");
            }
        } catch (UnsupportedOperationException exception) {
            throw new IllegalStateException(
                    "Framework service credential file requires POSIX permission support",
                    exception);
        } catch (IOException exception) {
            throw new IllegalStateException(
                    "Cannot inspect Framework service credential permissions", exception);
        }
    }

    private static String required(Properties properties, String key) {
        String value = properties.getProperty(key);
        if (value == null || value.isBlank())
            throw new IllegalStateException("Framework service credential file is missing " + key);
        return value.trim();
    }

    public record Credential(String clientId, String clientSecret) {
        public Credential {
            if (clientId == null
                    || clientId.isBlank()
                    || clientSecret == null
                    || clientSecret.isBlank())
                throw new IllegalArgumentException(
                        "Framework service client ID and secret are required");
            clientId = clientId.trim();
            clientSecret = clientSecret.trim();
        }

        /** 禁止异常或调试输出泄露原始凭据。 */
        @Override
        public String toString() {
            return "Credential[clientId=REDACTED, clientSecret=REDACTED]";
        }
    }
}
