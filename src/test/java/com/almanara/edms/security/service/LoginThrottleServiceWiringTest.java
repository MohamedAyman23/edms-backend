package com.almanara.edms.security.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.ResourcePropertySource;
import org.springframework.test.util.ReflectionTestUtils;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.security.config.SecurityRedis;
import com.almanara.edms.security.service.LoginThrottleService.Limit;
import com.almanara.edms.security.service.LoginThrottleService.Limits;

/** F3: Spring builds the throttle from the real application.properties with the approved limits. */
class LoginThrottleServiceWiringTest {

    @Test
    void approvedLimitsAreBoundFromApplicationProperties() throws Exception {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().getPropertySources()
                    .addFirst(new ResourcePropertySource(new ClassPathResource("application.properties")));
            context.registerBean(SecurityRedis.class, () -> mock(SecurityRedis.class));
            context.registerBean(AuditLogService.class, () -> mock(AuditLogService.class));
            context.register(LoginThrottleService.class);
            context.refresh();

            Limits limits = (Limits) ReflectionTestUtils.getField(context.getBean(LoginThrottleService.class),
                    "limits");

            assertThat(limits).isEqualTo(new Limits(
                    new Limit(5, Duration.ofMinutes(15)),
                    new Limit(20, Duration.ofMinutes(15)),
                    new Limit(100, Duration.ofMinutes(15)),
                    new Limit(3, Duration.ofHours(1)),
                    new Limit(30, Duration.ofMinutes(15)),
                    new Limit(10, Duration.ofHours(1))));
        }
    }
}
