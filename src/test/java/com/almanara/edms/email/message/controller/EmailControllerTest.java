package com.almanara.edms.email.message.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.web.GlobalExceptionHandler;
import com.almanara.edms.customer.entity.Customer;
import com.almanara.edms.customer.repository.CustomerRepository;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.selection.DocumentDataAccess;
import com.almanara.edms.email.delivery.EmailSender;
import com.almanara.edms.email.message.entity.EmailRecipient;
import com.almanara.edms.email.message.service.EmailService;
import com.almanara.edms.email.message.service.JpaEmailDeliveryStore;
import com.almanara.edms.file.service.FileStorageService;
import com.almanara.edms.shipment.entity.Shipment;
import com.almanara.edms.shipment.repository.ShipmentRepository;
import com.microsoft.graph.serviceclient.GraphServiceClient;

/**
 * POST /api/v1/emails through method security and the global error handling: EMAIL_SEND, request validation and
 * limits, attachment authorization and reference checks all happen before the email is queued; the answer is 202.
 */
class EmailControllerTest {

    private static final EmailService EMAILS = mock(EmailService.class);
    private static final GeneratedDocumentService DOCUMENTS = mock(GeneratedDocumentService.class);
    private static final DocumentDataAccess DATA_ACCESS = mock(DocumentDataAccess.class);
    private static final ShipmentRepository SHIPMENTS = mock(ShipmentRepository.class);
    private static final CustomerRepository CUSTOMERS = mock(CustomerRepository.class);

    /** Small limits so each one is easy to cross. */
    @Configuration
    @EnableMethodSecurity
    static class TestConfig {
        @Bean
        EmailController emailController() {
            return new EmailController(EMAILS, DOCUMENTS, DATA_ACCESS, SHIPMENTS, CUSTOMERS, 3, 100, 2, 1_000);
        }
    }

    private AnnotationConfigApplicationContext context;
    private MockMvc mvc;
    private final UUID emailId = UUID.randomUUID();
    private final UUID docId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        org.mockito.Mockito.reset(EMAILS, DOCUMENTS, DATA_ACCESS, SHIPMENTS, CUSTOMERS);
        context = new AnnotationConfigApplicationContext(TestConfig.class);
        mvc = MockMvcBuilders.standaloneSetup(context.getBean(EmailController.class))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        when(EMAILS.queue(any())).thenReturn(emailId);
        loginWith("EMAIL_SEND", "DOCUMENT_DOWNLOAD");
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        context.close();
    }

    // ------------------------------------------------------------ accepted

    @Test
    void aValidRequestIsQueuedAndAnswered202() throws Exception {
        givenDocument(docId, 400L);

        post("""
                {"to":[{"address":"to@example.com","name":"To"}],"cc":[{"address":"cc@example.com"}],
                 "bcc":[{"address":"bcc@example.com"}],"subject":"Invoice","bodyHtml":"<p>Hi</p>",
                 "attachments":[{"type":"DOCUMENT","documentId":"%s"}]}""".formatted(docId))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.id").value(emailId.toString()))
                .andExpect(jsonPath("$.status").value("QUEUED"));

        ArgumentCaptor<EmailService.QueueCommand> queued = ArgumentCaptor.forClass(EmailService.QueueCommand.class);
        verify(EMAILS).queue(queued.capture());
        EmailService.QueueCommand command = queued.getValue();
        assertThat(command.recipients()).extracting(EmailService.Recipient::type, EmailService.Recipient::address)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(EmailRecipient.Type.TO, "to@example.com"),
                        org.assertj.core.groups.Tuple.tuple(EmailRecipient.Type.CC, "cc@example.com"),
                        org.assertj.core.groups.Tuple.tuple(EmailRecipient.Type.BCC, "bcc@example.com"));
        assertThat(command.subject()).isEqualTo("Invoice");
        assertThat(command.bodyText()).isEmpty();
        assertThat(command.documentIds()).containsExactly(docId);
        verify(DATA_ACCESS).requireDocumentDataReadable(docId);
    }

    @Test
    void theApiPathCannotReachStorageOrTheMailProvider() {
        // the controller's collaborators: nothing that reads files or sends mail
        assertThat(Arrays.stream(EmailController.class.getConstructors()[0].getParameterTypes()))
                .doesNotContain(FileStorageService.class, GraphServiceClient.class, EmailSender.class,
                        JpaEmailDeliveryStore.class);
    }

    // ------------------------------------------------------------ authorization

    @Test
    void withoutEmailSendIs403AndNothingIsQueued() throws Exception {
        loginWith("DOCUMENT_DOWNLOAD");

        post(simple()).andExpect(status().isForbidden());

        verify(EMAILS, never()).queue(any());
    }

    @Test
    void anAttachmentWithoutDocumentDownloadIs403() throws Exception {
        loginWith("EMAIL_SEND");
        givenDocument(docId, 10L);

        post(withAttachments(docId)).andExpect(status().isForbidden());

        verify(EMAILS, never()).queue(any());
    }

    @Test
    void anAttachmentWhoseDataTheCallerCannotReadIs403() throws Exception {
        givenDocument(docId, 10L);
        doThrow(new AccessDeniedException("no")).when(DATA_ACCESS).requireDocumentDataReadable(docId);

        post(withAttachments(docId)).andExpect(status().isForbidden());

        verify(EMAILS, never()).queue(any());
    }

    @Test
    void aMissingDocumentIs404AndAnUngeneratedOneIs409() throws Exception {
        when(DOCUMENTS.getEntityOrThrow(docId)).thenThrow(new ResourceNotFoundException("Document not found"));
        post(withAttachments(docId)).andExpect(status().isNotFound());

        UUID draft = UUID.randomUUID();
        givenDocument(draft, null);
        post(withAttachments(draft)).andExpect(status().isConflict());

        verify(EMAILS, never()).queue(any());
    }

    // ------------------------------------------------------------ validation

    @Test
    void invalidRecipientsAre400() throws Exception {
        post(body("""
                "to":[{"address":"not-an-address"}]""")).andExpect(status().isBadRequest());
        post(body("""
                "to":[{"address":"to@example.com\\r\\nBcc: evil@example.com"}]""")).andExpect(status().isBadRequest());
        post(body("""
                "to":[{"address":"to@example.com","name":"A\\nB"}]""")).andExpect(status().isBadRequest());
        post(body("""
                "to":[],"cc":[]""")).andExpect(status().isBadRequest()); // no recipients at all
        post(body("""
                "to":[{"address":"a@x.com"},{"address":"b@x.com"}],"cc":[{"address":"c@x.com"}],
                "bcc":[{"address":"d@x.com"}]""")).andExpect(status().isBadRequest()); // 4 > 3

        verify(EMAILS, never()).queue(any());
    }

    @Test
    void nullListElementsAre400NotAServerError() throws Exception {
        post(body("""
                "to":[null]""")).andExpect(status().isBadRequest());
        post("""
                {"to":[{"address":"to@example.com"}],"subject":"s","bodyHtml":"b","attachments":[null]}""")
                .andExpect(status().isBadRequest());

        verify(EMAILS, never()).queue(any());
    }

    @Test
    void invalidSubjectsAndOversizedBodiesAre400() throws Exception {
        post("""
                {"to":[{"address":"to@example.com"}],"subject":"Hello\\r\\nBcc: evil@example.com","bodyHtml":"b"}""")
                .andExpect(status().isBadRequest());
        post("""
                {"to":[{"address":"to@example.com"}],"subject":"%s","bodyHtml":"b"}""".formatted("s".repeat(256)))
                .andExpect(status().isBadRequest());
        post("""
                {"to":[{"address":"to@example.com"}],"subject":"","bodyHtml":"b"}""")
                .andExpect(status().isBadRequest());
        post("""
                {"to":[{"address":"to@example.com"}],"subject":"s","bodyHtml":"%s"}""".formatted("x".repeat(101)))
                .andExpect(status().isBadRequest());

        verify(EMAILS, never()).queue(any());
    }

    @Test
    void attachmentCountAndTotalSizeLimitsAre400() throws Exception {
        UUID second = UUID.randomUUID();
        UUID third = UUID.randomUUID();
        givenDocument(docId, 600L);
        givenDocument(second, 600L);
        givenDocument(third, 10L);

        post(withAttachments(docId, second, third)).andExpect(status().isBadRequest()); // 3 > 2
        post(withAttachments(docId, second)).andExpect(status().isBadRequest()); // 1200 > 1000 bytes
        post(withAttachments(docId, docId)).andExpect(status().isAccepted()); // a duplicate counts once

        verify(EMAILS).queue(any());
    }

    @Test
    void unknownOrInactiveShipmentAndCustomerReferencesAre404() throws Exception {
        loginWith("EMAIL_SEND", "SHIPMENT_READ", "CUSTOMER_READ");
        UUID shipmentId = UUID.randomUUID();
        UUID customerId = UUID.randomUUID();
        when(SHIPMENTS.findById(shipmentId)).thenReturn(Optional.empty());
        post(withReferences(shipmentId, null)).andExpect(status().isNotFound());

        Customer inactive = new Customer();
        inactive.setActive(false);
        when(CUSTOMERS.findById(customerId)).thenReturn(Optional.of(inactive));
        post(withReferences(null, customerId)).andExpect(status().isNotFound());

        verify(EMAILS, never()).queue(any());

        Shipment shipment = new Shipment();
        when(SHIPMENTS.findById(shipmentId)).thenReturn(Optional.of(shipment));
        post(withReferences(shipmentId, null)).andExpect(status().isAccepted());
    }

    // BR-024: linking a shipment or customer needs read authority on it, checked before existence is revealed

    @Test
    void linkingAShipmentWithoutShipmentReadIsForbidden() throws Exception {
        UUID shipmentId = UUID.randomUUID();
        when(SHIPMENTS.findById(shipmentId)).thenReturn(Optional.of(new Shipment()));

        post(withReferences(shipmentId, null)).andExpect(status().isForbidden());

        verify(EMAILS, never()).queue(any());
    }

    @Test
    void linkingACustomerWithoutCustomerReadIsForbidden() throws Exception {
        UUID customerId = UUID.randomUUID();
        when(CUSTOMERS.findById(customerId)).thenReturn(Optional.of(new Customer()));

        post(withReferences(null, customerId)).andExpect(status().isForbidden());

        verify(EMAILS, never()).queue(any());
    }

    @Test
    void withoutReadAuthorityAnUnknownReferenceLooksTheSameAsAKnownOne() throws Exception {
        // 403 for both: the caller cannot probe which shipment or customer ids exist
        post(withReferences(UUID.randomUUID(), null)).andExpect(status().isForbidden());
        post(withReferences(null, UUID.randomUUID())).andExpect(status().isForbidden());
    }

    @Test
    void readAuthorityAllowsTheLinks() throws Exception {
        loginWith("EMAIL_SEND", "SHIPMENT_READ", "CUSTOMER_READ");
        UUID shipmentId = UUID.randomUUID();
        UUID customerId = UUID.randomUUID();
        when(SHIPMENTS.findById(shipmentId)).thenReturn(Optional.of(new Shipment()));
        when(CUSTOMERS.findById(customerId)).thenReturn(Optional.of(new Customer()));

        post(withReferences(shipmentId, customerId)).andExpect(status().isAccepted());

        verify(EMAILS).queue(any());
    }

    // ------------------------------------------------------------ helpers

    private ResultActions post(String json) throws Exception {
        return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/emails")
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private static String simple() {
        return "{\"to\":[{\"address\":\"to@example.com\"}],\"subject\":\"s\",\"bodyHtml\":\"b\"}";
    }

    private static String body(String recipients) {
        return "{" + recipients + ",\"subject\":\"s\",\"bodyHtml\":\"b\"}";
    }

    private static String withAttachments(UUID... documentIds) {
        String attachments = String.join(",", Arrays.stream(documentIds)
                .map(id -> "{\"type\":\"DOCUMENT\",\"documentId\":\"" + id + "\"}").toList());
        return "{\"to\":[{\"address\":\"to@example.com\"}],\"subject\":\"s\",\"bodyHtml\":\"b\",\"attachments\":["
                + attachments + "]}";
    }

    private static String withReferences(UUID shipmentId, UUID customerId) {
        return "{\"to\":[{\"address\":\"to@example.com\"}],\"subject\":\"s\",\"bodyHtml\":\"b\""
                + (shipmentId == null ? "" : ",\"shipmentId\":\"" + shipmentId + "\"")
                + (customerId == null ? "" : ",\"customerId\":\"" + customerId + "\"") + "}";
    }

    private static void givenDocument(UUID id, Long fileSize) {
        GeneratedDocument document = new GeneratedDocument();
        document.setId(id);
        document.setFileSize(fileSize);
        when(DOCUMENTS.getEntityOrThrow(id)).thenReturn(document);
    }

    private static void loginWith(String... authorities) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("alice", null,
                List.of(authorities).stream().map(SimpleGrantedAuthority::new).toList()));
    }
}
