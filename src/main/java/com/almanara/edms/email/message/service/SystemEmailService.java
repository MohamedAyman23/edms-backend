package com.almanara.edms.email.message.service;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.util.HtmlUtils;

import com.almanara.edms.email.delivery.EmailSender;
import com.almanara.edms.email.delivery.OutgoingEmail;
import com.almanara.edms.email.entity.EmailTemplate;
import com.almanara.edms.email.repository.EmailTemplateRepository;

import lombok.extern.slf4j.Slf4j;

/**
 * Sends an email that the system itself sends (no authenticated user), such as the password reset link, through the
 * one mail provider ({@link EmailSender}). Unlike user emails it is never stored: the reset link carries a raw token
 * that must exist only in the email. It is sent after the caller's transaction commits (so a rolled-back token is
 * never mailed), best effort: a failure is logged by class name and the user can ask again. The provider call runs on
 * one background thread, so the request's response time does not reveal whether an email was sent (user
 * enumeration on forgot-password); a full queue drops the email with a log line.
 * <p>
 * The template markup is trusted and renders as written. Variable values are not: each is HTML-escaped before it is
 * put into the body (so it renders as text and cannot break out of a quoted attribute); the subject is plain text and
 * gets the raw values.
 */
@Slf4j
@Service
public class SystemEmailService implements DisposableBean {

    private final EmailTemplateRepository templates;
    private final EmailSender sender;
    private final String senderMailbox;
    private final Executor executor;

    @Autowired
    public SystemEmailService(EmailTemplateRepository templates, EmailSender sender,
            @Value("${microsoft.graph.sender-email}") String senderMailbox) {
        this(templates, sender, senderMailbox, new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(100), runnable -> {
                    Thread thread = new Thread(runnable, "system-email");
                    thread.setDaemon(true);
                    return thread;
                }));
    }

    SystemEmailService(EmailTemplateRepository templates, EmailSender sender, String senderMailbox,
            Executor executor) {
        this.templates = templates;
        this.sender = sender;
        this.senderMailbox = senderMailbox;
        this.executor = executor;
    }

    @Override
    public void destroy() throws InterruptedException {
        if (executor instanceof ExecutorService service) {
            service.shutdown();
            service.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    /** Renders the template now and sends it after the current transaction commits (at once if none is active). */
    public void sendFromTemplateAfterCommit(String to, String templateName, Map<String, ?> variables) {
        EmailTemplate template = templates.findByName(templateName)
                .orElseThrow(() -> new IllegalStateException("Email template not found: " + templateName));
        String subject = replace(template.getSubject(), variables, false)
                .replace('\r', ' ').replace('\n', ' '); // a subject is one line
        String bodyHtml = replace(template.getBody(), variables, true);
        OutgoingEmail email = new OutgoingEmail(null, senderMailbox, List.of(new OutgoingEmail.Address(to, null)),
                null, null, subject, bodyHtml, null, null);

        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    send(templateName, email);
                }
            });
        } else {
            send(templateName, email);
        }
    }

    private void send(String templateName, OutgoingEmail email) {
        try {
            executor.execute(() -> {
                try {
                    sender.send(email);
                    log.info("System email '{}' sent", templateName);
                } catch (RuntimeException e) {
                    log.error("System email '{}' failed: {}", templateName, e.getClass().getSimpleName());
                }
            });
        } catch (RejectedExecutionException e) {
            log.error("System email '{}' dropped: the send queue is full", templateName);
        }
    }

    private static String replace(String content, Map<String, ?> variables, boolean escapeHtml) {
        if (content == null) {
            return "";
        }
        String result = content;
        if (variables != null) {
            for (Map.Entry<String, ?> entry : variables.entrySet()) {
                String value = entry.getValue() == null ? "" : entry.getValue().toString();
                if (escapeHtml) {
                    value = HtmlUtils.htmlEscape(value, "UTF-8"); // escapes only & < > " '
                }
                result = result.replace("{{" + entry.getKey() + "}}", value);
            }
        }
        return result;
    }
}
