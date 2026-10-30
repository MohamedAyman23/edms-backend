package com.almanara.edms.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.github.dockerjava.api.command.InspectContainerResponse;
import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.Ports;

/**
 * What {@link LoopbackContainers#bind} does at runtime, read back from Docker: only the declared ports are published,
 * each on 127.0.0.1 only, and ports the image declares itself (RabbitMQ's epmd, TLS, management and clustering ports)
 * are not published at all. Skipped (not passed) without Docker.
 */
@Testcontainers(disabledWithoutDocker = true)
class LoopbackContainersTest {

    @Test
    void onlyTheDeclaredPortIsPublishedAndOnlyOnLoopback() {
        try (GenericContainer<?> rabbit = LoopbackContainers.bind(new GenericContainer<>("rabbitmq:3.13-alpine"))
                .withExposedPorts(5672)
                .waitingFor(Wait.forLogMessage(".*Server startup complete.*", 1))) {
            rabbit.start();
            InspectContainerResponse info = rabbit.getContainerInfo();

            assertThat(info.getConfig().getExposedPorts()).as("the image declares more ports than the test")
                    .extracting(ExposedPort::getPort).contains(5672, 4369, 25672);
            assertThat(info.getHostConfig().getPublishAllPorts()).isNotEqualTo(Boolean.TRUE);
            Map<ExposedPort, Ports.Binding[]> published = publishedPorts(info);
            assertThat(published.keySet()).extracting(ExposedPort::getPort).containsExactly(5672);
            assertThat(published.get(ExposedPort.tcp(5672))).isNotEmpty()
                    .allSatisfy(binding -> assertThat(binding.getHostIp()).isEqualTo("127.0.0.1"));
            assertThat(rabbit.getMappedPort(5672)).isPositive();
        }
    }

    @Test
    void aContainerWithoutDeclaredPortsPublishesNothing() {
        try (GenericContainer<?> redis = LoopbackContainers.bind(new GenericContainer<>("redis:7-alpine"))
                .waitingFor(Wait.forLogMessage(".*Ready to accept connections.*", 1))) {
            redis.start();
            InspectContainerResponse info = redis.getContainerInfo();

            assertThat(info.getConfig().getExposedPorts()).as("the image declares 6379")
                    .extracting(ExposedPort::getPort).contains(6379);
            assertThat(publishedPorts(info)).isEmpty();
        }
    }

    /** Ports with at least one host binding, as Docker reports them for the running container. */
    private static Map<ExposedPort, Ports.Binding[]> publishedPorts(InspectContainerResponse info) {
        Map<ExposedPort, Ports.Binding[]> bindings = info.getNetworkSettings().getPorts().getBindings();
        return bindings.entrySet().stream()
                .filter(e -> e.getValue() != null && e.getValue().length > 0 && Objects.nonNull(e.getValue()[0]))
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }
}
