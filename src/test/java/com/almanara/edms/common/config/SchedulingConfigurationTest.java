package com.almanara.edms.common.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskSchedulingAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * The scheduled jobs share Boot's task scheduler. The shipped properties give it two threads (Boot default: one), so
 * the Government File storage-cleanup retry cannot hold up the outbox publisher; no profile overrides this, and
 * nothing else about scheduling is configured.
 */
class SchedulingConfigurationTest {

    @Configuration
    @EnableScheduling
    static class Scheduling {
    }

    private static Properties effective(String profile) throws IOException {
        Properties properties = load("/application.properties");
        if (profile != null) {
            properties.putAll(load("/application-" + profile + ".properties"));
        }
        return properties;
    }

    private static Properties load(String resource) throws IOException {
        Properties properties = new Properties();
        try (InputStream in = SchedulingConfigurationTest.class.getResourceAsStream(resource)) {
            assertThat(in).as(resource).isNotNull();
            properties.load(in);
        }
        return properties;
    }

    private static ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(TaskSchedulingAutoConfiguration.class))
                .withUserConfiguration(Scheduling.class);
    }

    @Test
    void everyProfileRunsTheSchedulerOnTwoThreadsAndSetsNothingElseAboutScheduling() throws IOException {
        for (String profile : new String[] { null, "dev", "prod" }) {
            Properties properties = effective(profile);
            assertThat(properties.getProperty("spring.task.scheduling.pool.size")).as(String.valueOf(profile))
                    .isEqualTo("2");
            assertThat(properties.stringPropertyNames()).as(String.valueOf(profile))
                    .filteredOn(name -> name.startsWith("spring.task.") || name.startsWith("spring.threads."))
                    .containsExactly("spring.task.scheduling.pool.size");
        }
    }

    @Test
    void theShippedValueGivesTheTaskSchedulerTwoThreads() throws IOException {
        String size = effective(null).getProperty("spring.task.scheduling.pool.size");
        runner().withPropertyValues("spring.task.scheduling.pool.size=" + size).run(ctx -> {
            assertThat(ctx).hasNotFailed();
            assertThat(ctx.getBean(ThreadPoolTaskScheduler.class).getScheduledThreadPoolExecutor().getCorePoolSize())
                    .isEqualTo(2);
        });
        // without it, Boot's default single thread would be shared by every scheduled job
        runner().run(ctx -> assertThat(ctx.getBean(ThreadPoolTaskScheduler.class).getScheduledThreadPoolExecutor()
                .getCorePoolSize()).isEqualTo(1));
    }
}
