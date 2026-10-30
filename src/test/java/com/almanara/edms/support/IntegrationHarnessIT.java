package com.almanara.edms.support;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * The harness itself: the full-stack tests play the RabbitMQ consumer's part, so no listener container may run.
 * Runs after other test contexts in a full build, so it also covers the restart of this cached context (which once
 * started every listener; see {@link EdmsApiIntegrationTest.NonStartingListenerRegistry}).
 */
class IntegrationHarnessIT extends EdmsApiIntegrationTest {

    @Autowired RabbitListenerEndpointRegistry listeners;

    @Test
    void noRabbitListenerContainerRuns() {
        assertThat(listeners.getListenerContainers()).as("the application's @RabbitListener containers").isNotEmpty();
        assertThat(listeners.getListenerContainers()).noneMatch(container -> container.isRunning());
    }
}
