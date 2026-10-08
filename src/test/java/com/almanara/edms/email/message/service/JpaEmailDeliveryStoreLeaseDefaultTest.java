package com.almanara.edms.email.message.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Constructor;
import java.lang.reflect.Parameter;
import java.util.Arrays;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;

/**
 * The PROCESSING lease must outlast the worst-case Graph send (~16 min with the SDK defaults), or recovery re-queues
 * an email that is still being sent: the default is 30 minutes.
 */
class JpaEmailDeliveryStoreLeaseDefaultTest {

    @Test
    void theProcessingLeaseDefaultsToThirtyMinutes() {
        Constructor<?> constructor = JpaEmailDeliveryStore.class.getConstructors()[0];

        String lease = Arrays.stream(constructor.getParameters())
                .map(Parameter::getAnnotations)
                .flatMap(Arrays::stream)
                .filter(Value.class::isInstance)
                .map(annotation -> ((Value) annotation).value())
                .filter(value -> value.startsWith("${app.email.processing-lease-minutes:"))
                .findFirst()
                .orElseThrow();

        assertThat(lease).isEqualTo("${app.email.processing-lease-minutes:30}");
    }
}
