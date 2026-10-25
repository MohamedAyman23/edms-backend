package com.almanara.edms.common.config;

import java.util.List;

import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.context.EnvironmentAware;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * The dev profile's datasource, Redis and RabbitMQ credentials have no fallback. Configuration properties keep an
 * unresolvable {@code ${VAR}} as literal text, so without this check a missing variable would be sent as the password
 * and fail later as a vague authentication error. Runs as a bean factory post-processor, before any connection is made.
 */
@Component
@Profile("dev")
public class DevCredentialsGuard implements BeanFactoryPostProcessor, EnvironmentAware {

    static final List<String> REQUIRED = List.of("spring.datasource.password", "spring.data.redis.password",
            "spring.rabbitmq.username", "spring.rabbitmq.password");

    private Environment environment;

    @Override
    public void setEnvironment(Environment environment) {
        this.environment = environment;
    }

    @Override
    public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) {
        check(environment);
    }

    /** Throws for a missing (the exception names the variable) or blank credential; never includes a value. */
    static void check(Environment environment) {
        for (String key : REQUIRED) {
            String value = environment.getProperty(key);
            if (value == null || value.isBlank()) {
                throw new IllegalStateException(key + " must be set for the dev profile");
            }
        }
    }
}
