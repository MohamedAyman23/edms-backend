package com.almanara.edms.email.controller;

import com.almanara.edms.common.config.RabbitMQConfig;
import com.almanara.edms.email.dto.SendEmailRequest;
import com.almanara.edms.email.dto.SendEmailResponse;
import com.almanara.edms.email.service.GraphEmailService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/email/send")
@RequiredArgsConstructor
public class EmailSendController {

    private final GraphEmailService graphEmailService;
    private final RabbitTemplate rabbitTemplate;

    @PostMapping("/sync")
    @PreAuthorize("hasAuthority('EMAIL_SEND')")
    public ResponseEntity<SendEmailResponse> sendSync(@Valid @RequestBody SendEmailRequest request) {
        graphEmailService.sendEmailFromTemplate(request);
        return ResponseEntity.ok(new SendEmailResponse("Email sent successfully", "SUCCESS", null));
    }

    @PostMapping("/async")
    @PreAuthorize("hasAuthority('EMAIL_SEND')")
    public ResponseEntity<SendEmailResponse> sendAsync(@Valid @RequestBody SendEmailRequest request) {
        String jobId = UUID.randomUUID().toString();
        rabbitTemplate.convertAndSend(
                RabbitMQConfig.EMAIL_EXCHANGE,
                RabbitMQConfig.EMAIL_ROUTING_KEY,
                request
        );
        return ResponseEntity.accepted().body(
                new SendEmailResponse("Email queued for sending", "QUEUED", jobId)
        );
    }
}