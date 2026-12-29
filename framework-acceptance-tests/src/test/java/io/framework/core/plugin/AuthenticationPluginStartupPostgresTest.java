package io.framework.core.plugin;

import static org.assertj.core.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.io.TempDir;

/** Proves deployment uses a single external authentication JAR; Core does not package it. */
@EnabledIf("io.framework.core.plugin.LocalPostgresSupport#available")
class AuthenticationPluginStartupPostgresTest {
    private static final String WITHOUT = "framework_auth_missing_test";
    private static final String WITH = "framework_auth_startup_test";
    @TempDir Path directory;

    @BeforeAll
    static void prepare() {
        LocalPostgresSupport.recreateDatabase(WITHOUT);
        LocalPostgresSupport.recreateDatabase(WITH);
    }

    @Test
    void missingAuthenticationImplementationFailsStartup() throws Exception {
        Path log = directory.resolve("without-auth.log");
        Process process = start(WITHOUT, log, false);
        try {
            assertThat(process.waitFor(30, TimeUnit.SECONDS)).isTrue();
            assertThat(process.exitValue()).isNotZero();
            assertThat(read(log)).contains("ServiceAuthentication");
        } finally {
            stop(process);
        }
    }

    @Test
    void aSingleStartupPluginProvidesLoginWhileUnauthenticatedGateRequestsAreRejected()
            throws Exception {
        Path log = directory.resolve("with-auth.log");
        Process process = start(WITH, log, true);
        try {
            long deadline = System.nanoTime() + Duration.ofSeconds(40).toNanos();
            String output;
            while (!(output = read(log)).contains("Started FrameworkCoreApplication")
                    && process.isAlive()
                    && System.nanoTime() < deadline) process.waitFor(150, TimeUnit.MILLISECONDS);
            assertThat(output).contains("Started FrameworkCoreApplication");
            var port = Pattern.compile("Tomcat started on port (\\d+)").matcher(output);
            assertThat(port.find()).isTrue();
            String base = "http://127.0.0.1:" + port.group(1);
            var client =
                    java.net.http.HttpClient.newBuilder()
                            .connectTimeout(Duration.ofSeconds(3))
                            .build();
            var challenge =
                    client.send(
                            java.net.http.HttpRequest.newBuilder(
                                            java.net.URI.create(base + "/auth/human/captcha"))
                                    .timeout(Duration.ofSeconds(3))
                                    .POST(java.net.http.HttpRequest.BodyPublishers.noBody())
                                    .build(),
                            java.net.http.HttpResponse.BodyHandlers.ofString());
            assertThat(challenge.statusCode()).isEqualTo(200);
            assertThat(challenge.body()).contains("challengeId");
            var catalog =
                    client.send(
                            java.net.http.HttpRequest.newBuilder(
                                            java.net.URI.create(base + "/gate/catalog"))
                                    .timeout(Duration.ofSeconds(3))
                                    .GET()
                                    .build(),
                            java.net.http.HttpResponse.BodyHandlers.ofString());
            assertThat(catalog.statusCode()).isEqualTo(401);
        } finally {
            stop(process);
        }
    }

    private Process start(String database, Path log, boolean includeAuthentication)
            throws Exception {
        Path core =
                Path.of("..", "framework-core", "target", "framework-core-0.1.0-SNAPSHOT.jar")
                        .toAbsolutePath()
                        .normalize();
        Path auth =
                Path.of(
                                "..",
                                "framework-plugin-auth",
                                "target",
                                "framework-plugin-auth-0.1.0-SNAPSHOT.jar")
                        .toAbsolutePath()
                        .normalize();
        assertThat(core).exists();
        assertThat(auth).exists();
        var command = new java.util.ArrayList<String>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        if (includeAuthentication) command.add("-Dloader.path=" + auth);
        command.addAll(java.util.List.of("-jar", core.toString(), "--server.port=0"));
        var builder =
                new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile());
        var environment = builder.environment();
        environment.remove("LOADER_PATH");
        environment.remove("JAVA_TOOL_OPTIONS");
        environment.put("DATABASE_URL", LocalPostgresSupport.jdbcUrl(database));
        environment.put("DATABASE_USERNAME", LocalPostgresSupport.USER);
        environment.put("DATABASE_PASSWORD", LocalPostgresSupport.PASSWORD);
        environment.put(
                "FRAMEWORK_SERVICE_TOKEN_SIGNING_SECRET",
                "startup-test-only-signing-key-at-least-32-bytes");
        environment.put("FRAMEWORK_AUTH_GATE_AUDIENCE_URI", "https://framework.test/gate");
        environment.put(
                "FRAMEWORK_SECRET_MATERIAL_MASTER_KEY",
                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=");
        environment.put("FRAMEWORK_SECRET_MATERIAL_KEY_VERSION", "v1");
        environment.put("FRAMEWORK_INITIAL_ADMINISTRATOR_ENABLED", "false");
        environment.put("FRAMEWORK_BUILTIN_MCP_ENABLED", "false");
        environment.put("FRAMEWORK_PLUGIN_ENABLED", "false");
        return builder.start();
    }

    private String read(Path log) throws Exception {
        if (!Files.exists(log)) return "";
        try (var input = Files.newInputStream(log)) {
            byte[] bytes = input.readNBytes(1024 * 1024 + 1);
            assertThat(bytes.length).isLessThanOrEqualTo(1024 * 1024);
            return new String(bytes, StandardCharsets.UTF_8);
        }
    }

    private void stop(Process process) throws InterruptedException {
        process.destroy();
        if (!process.waitFor(5, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            assertThat(process.waitFor(5, TimeUnit.SECONDS)).isTrue();
        }
    }
}
