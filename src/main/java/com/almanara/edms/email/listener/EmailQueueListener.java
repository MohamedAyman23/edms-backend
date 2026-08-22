package com.almanara.edms.email.listener;

import com.almanara.edms.common.config.RabbitMQConfig;
import com.almanara.edms.email.dto.SendEmailRequest;
import com.almanara.edms.email.service.GraphEmailService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class EmailQueueListener {

    private final GraphEmailService graphEmailService;

    @RabbitListener(queues = RabbitMQConfig.EMAIL_QUEUE, containerFactory = "emailRetryContainerFactory")
    public void processEmail(SendEmailRequest request) {
        log.info("[RabbitMQ] Processing email to {} with template {}", request.to(), request.templateName());

        try {
            graphEmailService.sendEmailFromTemplate(request);
            log.info("[RabbitMQ] Email sent successfully to {}", request.to());
        } catch (Exception e) {
            log.error("[RabbitMQ] Failed to send email to {}: {}", request.to(), e.getMessage(), e);
            // Re-throw to send to DLQ based on RabbitMQ config
            throw new RuntimeException("Email processing failed", e);
        }
    }
}