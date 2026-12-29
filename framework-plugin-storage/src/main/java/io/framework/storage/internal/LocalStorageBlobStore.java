package io.framework.storage.internal;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** LOCAL provider 的受根目录约束的物理对象读写。 */
final class LocalStorageBlobStore {
    private final Path root;

    LocalStorageBlobStore(String root) {
        this.root = Path.of(root).toAbsolutePath().normalize();
    }

    void write(String key, byte[] content) {
        Path path = resolve(key);
        try {
            Path parent = path.getParent();
            if (parent == null)
                throw new IOException("Storage object path has no parent");
            Files.createDirectories(parent);
            if (!Files.exists(path))
                Files.write(path, content);
        } catch (IOException exception) {
            throw failure("Failed to write object material", exception);
        }
    }

    byte[] read(String key) {
        Path path = resolve(key);
        try {
            return Files.readAllBytes(path);
        } catch (IOException exception) {
            throw failure("Failed to read object material", exception);
        }
    }

    void delete(String key) {
        Path path;
        try {
            path = resolve(key);
        } catch (ResponseStatusException exception) {
            return;
        }
        try {
            Files.deleteIfExists(path);
        } catch (IOException exception) {
            throw failure("Failed to delete object material", exception);
        }
    }

    private Path resolve(String key) {
        Path path = root.resolve(key).normalize();
        if (!path.startsWith(root))
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Invalid storage key");
        return path;
    }

    private static ResponseStatusException failure(String message, IOException cause) {
        return new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, message, cause);
    }
}
