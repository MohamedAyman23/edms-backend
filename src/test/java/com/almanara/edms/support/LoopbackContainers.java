package com.almanara.edms.support;

import java.util.Arrays;

import org.testcontainers.containers.GenericContainer;

import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;

/**
 * Publishes every exposed port of a test container on the loopback interface only. Docker's default publishes on all
 * host interfaces, which would make a test database or broker reachable from the network for the duration of a run.
 * Each port keeps a random host port; {@code getHost()} and {@code getMappedPort()} work as before.
 * {@code TestContainerLoopbackGuardTest} fails when a test starts a container without it.
 */
public final class LoopbackContainers {

    private LoopbackContainers() {
    }

    public static <T extends GenericContainer<?>> T bind(T container) {
        container.withCreateContainerCmdModifier(cmd -> {
            // Never let Docker publish image-EXPOSEd ports the test did not declare (e.g. RabbitMQ's epmd/25672)
            cmd.getHostConfig().withPublishAllPorts(false);
            ExposedPort[] exposed = cmd.getExposedPorts();
            if (exposed == null || exposed.length == 0) {
                return;
            }
            cmd.getHostConfig().withPortBindings(Arrays.stream(exposed)
                    .map(port -> new PortBinding(Ports.Binding.bindIp("127.0.0.1"), port))
                    .toList());
        });
        return container;
    }
}
