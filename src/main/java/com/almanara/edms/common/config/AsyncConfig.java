package com.almanara.edms.common.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;

@Configuration
public class AsyncConfig {

    @Bean(name = "documentGenerationExecutor")
    public Executor documentGenerationExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(5);
        executor.setQueueCapacity(50);
        executor.setThreadNamePrefix("doc-gen-");
        executor.initialize();
        return executor;
    }

    @Bean(name = "emailExecutor")
    public Executor emailExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(3);
        executor.setQueueCapacity(20);
        executor.setThreadNamePrefix("email-");
        executor.initialize();
        return executor;
    }

    /**
     * Fires on every create/update/delete/purge across every module — far
     * higher call volume than doc-gen or email, so it needs its own
     * bounded pool rather than sharing one of theirs (which would let a
     * burst of audit writes starve document generation, or vice versa).
     * <p>
     * Referenced explicitly via @Async("auditLogExecutor") — with more
     * than one Executor bean in the context and no bean named
     * "taskExecutor", any @Async method left unqualified silently falls
     * back to Spring's SimpleAsyncExecutor (unbounded thread-per-call, no
     * pooling), not this one. Every @Async method in this codebase must
     * name its executor explicitly — see also
     * DocumentEngineService.generateDocumentAsync, which needs the same
     * explicit @Async("documentGenerationExecutor") qualifier.
     */
    @Bean(name = "auditLogExecutor")
    public Executor auditLogExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(5);
        executor.setQueueCapacity(200);
        executor.setThreadNamePrefix("audit-");
        executor.initialize();
        return executor;
    }
}