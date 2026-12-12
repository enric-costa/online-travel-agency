package com.ota.integration;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

/**
 * Nine real mock provider processes, one per provider and {@link MockBehaviour}, started in parallel
 * from the built mock jar. A scenario picks one behaviour per provider through {@link #baseUrl}.
 *
 * <p>Each provider has a fixed wire format, so a scenario cannot swap one mock for another; that is
 * why every behaviour has its own process. {@link #start()} skips the calling test class through a
 * JUnit assumption, with the reason, when the jar is missing or a process is not healthy in time.
 */
public final class MockFleet implements AutoCloseable {

    /** System property that names the mock jar. */
    public static final String JAR_PROPERTY = "mock.jar";

    /** First day of every mock catalogue. */
    public static final LocalDate START_DATE = LocalDate.of(2026, 12, 12);
    /** Number of catalogue days, so the window is {@code START_DATE} to {@code START_DATE + 6}. */
    public static final int DAYS = 7;
    /** A date inside the window that every mock catalogue covers. */
    public static final LocalDate SEARCH_DATE = START_DATE.plusDays(2);

    /** Same seed in all mocks, as spec 009 requires, so they describe the same flights. */
    static final String SEED = "42";

    private static final String MIN_PER_DAY = "20";
    private static final String MAX_PER_DAY = "40";
    private static final Duration STARTUP_LIMIT = Duration.ofSeconds(60);
    private static final Duration POLL_INTERVAL = Duration.ofMillis(200);

    private static final Map<Provider, FormatSpec> FORMATS = Map.of(
            Provider.ALPHA, new FormatSpec("ALPHA", "JSON"),
            Provider.BETA, new FormatSpec("BETA", "XML"),
            Provider.GAMMA, new FormatSpec("GAMMA", "CSV"));

    /** The three simulated providers. */
    public enum Provider { ALPHA, BETA, GAMMA }

    private record FormatSpec(String id, String format) { }

    private record Instance(Process process, int port) { }

    private final Map<Provider, Map<MockBehaviour, Instance>> instances;

    private MockFleet(Map<Provider, Map<MockBehaviour, Instance>> instances) {
        this.instances = instances;
    }

    /**
     * Starts all nine mocks and waits for their {@code /health}. Aborts the test class through a
     * JUnit assumption when the jar is missing or a process does not become healthy in time.
     */
    public static MockFleet start() {
        Path jar = locateJar();
        assumeTrue(jar != null && Files.isRegularFile(jar), () -> "Mock jar not found. Build it with "
                + "'mvn -f mock/pom.xml package -DskipTests' or set -D" + JAR_PROPERTY + "=<path>.");

        Map<Provider, Map<MockBehaviour, Instance>> started = new EnumMap<>(Provider.class);
        try {
            List<CompletableFuture<Void>> launches = Stream.of(Provider.values())
                    .flatMap(provider -> Stream.of(MockBehaviour.values())
                            .map(behaviour -> launch(jar, provider, behaviour, started)))
                    .toList();
            CompletableFuture.allOf(launches.toArray(CompletableFuture[]::new)).join();
        } catch (RuntimeException e) {
            stopAll(started);
            assumeTrue(false, "Mock fleet could not be started: " + rootMessage(e));
        }
        MockFleet fleet = new MockFleet(started);
        try {
            fleet.awaitHealthy();
        } catch (RuntimeException e) {
            fleet.close();
            assumeTrue(false, "Mock fleet is not healthy: " + rootMessage(e));
        }
        return fleet;
    }

    /** The base URL of the mock that serves {@code provider} with {@code behaviour}. */
    public String baseUrl(Provider provider, MockBehaviour behaviour) {
        return "http://localhost:" + instances.get(provider).get(behaviour).port();
    }

    @Override
    public void close() {
        stopAll(instances);
    }

    private static CompletableFuture<Void> launch(Path jar, Provider provider, MockBehaviour behaviour,
            Map<Provider, Map<MockBehaviour, Instance>> registry) {
        return CompletableFuture.runAsync(() -> {
            int port = freePort();
            FormatSpec spec = FORMATS.get(provider);
            ProcessBuilder builder = new ProcessBuilder(javaExecutable(), "-jar", jar.toString());
            Map<String, String> env = builder.environment();
            env.put("SERVER_PORT", String.valueOf(port));
            env.put("MOCK_PROVIDER_ID", spec.id());
            env.put("MOCK_FORMAT", spec.format());
            env.put("MOCK_SEED", SEED);
            env.put("MOCK_START_DATE", START_DATE.toString());
            env.put("MOCK_DAYS", String.valueOf(DAYS));
            env.put("MOCK_MIN_ITINERARIES_PER_DAY", MIN_PER_DAY);
            env.put("MOCK_MAX_ITINERARIES_PER_DAY", MAX_PER_DAY);
            env.put("MOCK_MIN_LATENCY_MS", String.valueOf(behaviour.minLatencyMs()));
            env.put("MOCK_MAX_LATENCY_MS", String.valueOf(behaviour.maxLatencyMs()));
            env.put("MOCK_FAILURE_PERCENT", String.valueOf(behaviour.failurePercent()));
            builder.redirectErrorStream(true);
            builder.redirectOutput(ProcessBuilder.Redirect.DISCARD);
            try {
                Process process = builder.start();
                synchronized (registry) {
                    registry.computeIfAbsent(provider, p -> new EnumMap<>(MockBehaviour.class))
                            .put(behaviour, new Instance(process, port));
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }

    private void awaitHealthy() {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        Instant deadline = Instant.now().plus(STARTUP_LIMIT);
        List<CompletableFuture<Void>> checks = instances.entrySet().stream()
                .flatMap(byProvider -> byProvider.getValue().entrySet().stream()
                        .map(byBehaviour -> CompletableFuture.runAsync(() -> awaitHealthy(client,
                                byBehaviour.getValue(), deadline,
                                byProvider.getKey() + "/" + byBehaviour.getKey()))))
                .toList();
        CompletableFuture.allOf(checks.toArray(CompletableFuture[]::new)).join();
    }

    private static void awaitHealthy(HttpClient client, Instance instance, Instant deadline, String name) {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + instance.port() + "/health"))
                .timeout(Duration.ofSeconds(2))
                .GET()
                .build();
        while (Instant.now().isBefore(deadline)) {
            if (!instance.process().isAlive()) {
                throw new IllegalStateException("mock " + name + " exited with code "
                        + instance.process().exitValue());
            }
            try {
                HttpResponse<Void> response = client.send(request, HttpResponse.BodyHandlers.discarding());
                if (response.statusCode() == 200) {
                    return;
                }
            } catch (IOException e) {
                // not listening yet, try again
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted while waiting for mock " + name, e);
            }
            try {
                Thread.sleep(POLL_INTERVAL.toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted while waiting for mock " + name, e);
            }
        }
        throw new IllegalStateException("mock " + name + " not healthy within " + STARTUP_LIMIT.toSeconds() + " s");
    }

    private static void stopAll(Map<Provider, Map<MockBehaviour, Instance>> registry) {
        synchronized (registry) {
            registry.values().stream()
                    .flatMap(byBehaviour -> byBehaviour.values().stream())
                    .map(Instance::process)
                    .forEach(Process::destroyForcibly);
            registry.clear();
        }
    }

    /** The jar from {@code -Dmock.jar}, or the single {@code mock/target/*.jar} that is not {@code *.original}. */
    private static Path locateJar() {
        String configured = System.getProperty(JAR_PROPERTY);
        if (configured != null && !configured.isBlank()) {
            return Path.of(configured);
        }
        return Stream.of(Path.of("..", "mock", "target"), Path.of("mock", "target"))
                .filter(Files::isDirectory)
                .map(MockFleet::singleJarIn)
                .filter(path -> path != null)
                .findFirst()
                .orElse(null);
    }

    private static Path singleJarIn(Path directory) {
        try (Stream<Path> files = Files.list(directory)) {
            List<Path> jars = files
                    .filter(path -> path.getFileName().toString().endsWith(".jar"))
                    .toList();
            return jars.size() == 1 ? jars.get(0).toAbsolutePath().normalize() : null;
        } catch (IOException e) {
            return null;
        }
    }

    private static int freePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String javaExecutable() {
        return Path.of(System.getProperty("java.home"), "bin", "java").toString();
    }

    private static String rootMessage(Throwable error) {
        Throwable root = error;
        while (root.getCause() != null) {
            root = root.getCause();
        }
        return root.getMessage() != null ? root.getMessage() : root.getClass().getSimpleName();
    }
}
