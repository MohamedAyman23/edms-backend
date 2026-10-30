package com.almanara.edms.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * Every container a test creates publishes its declared ports on the loopback interface only and nothing else: each
 * creation must be the direct argument of {@link LoopbackContainers#bind}, and only that helper may decide port
 * publishing. There are no exemptions. {@code LoopbackContainersTest} proves what the helper does at runtime.
 */
class TestContainerLoopbackGuardTest {

    /** Any Testcontainers container class ({@code ...Container}), raw or generic; the shipment entity is excluded. */
    private static final String CONTAINER = "new\\s+(?!Container\\b)\\w*Container\\s*(<[^>]*>)?\\s*\\(";
    private static final Pattern CREATES_CONTAINER = Pattern.compile(CONTAINER);
    private static final Pattern BOUND_CONTAINER = Pattern.compile("LoopbackContainers\\.bind\\(\\s*" + CONTAINER);
    /** Calls that publish ports (or bypass publishing) outside the helper. */
    private static final Pattern PUBLISHES_PORTS = Pattern.compile("withPortBindings|setPortBindings|withFixedExposedPort"
            + "|addFixedExposedPort|withPublishAllPorts|new\\s+PortBinding\\b|withNetworkMode\\(\\s*\"host\"");

    @Test
    void everyTestContainerIsBoundToLoopbackAndNothingElsePublishesPorts() throws IOException {
        List<String> unbound = new ArrayList<>();
        List<String> publishing = new ArrayList<>();
        int containers = 0;
        try (Stream<Path> files = Files.walk(Path.of("src/test/java"))) {
            for (Path file : files.filter(p -> p.toString().endsWith(".java")).sorted().toList()) {
                String name = file.getFileName().toString();
                if (name.equals("TestContainerLoopbackGuardTest.java") || name.equals("LoopbackContainers.java")) {
                    continue;
                }
                String source = Files.readString(file);
                long created = CREATES_CONTAINER.matcher(source).results().count();
                containers += (int) created;
                if (created != BOUND_CONTAINER.matcher(source).results().count()) {
                    unbound.add(file.toString());
                }
                if (PUBLISHES_PORTS.matcher(source).find()) {
                    publishing.add(file.toString());
                }
            }
        }
        assertThat(containers).as("container creations found (scan ran in the project root)").isPositive();
        assertThat(unbound).as("test classes creating a container not wrapped in LoopbackContainers.bind").isEmpty();
        assertThat(publishing).as("test classes publishing ports outside LoopbackContainers").isEmpty();
    }
}
