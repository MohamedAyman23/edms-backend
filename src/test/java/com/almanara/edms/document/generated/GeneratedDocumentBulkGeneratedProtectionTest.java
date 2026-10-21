package com.almanara.edms.document.generated;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.config.JacksonConfig;
import com.almanara.edms.common.outbox.service.OutboxMessagePublisher;
import com.almanara.edms.document.engine.controller.DocumentGenerationController;
import com.almanara.edms.document.engine.dto.UnifiedDocumentGenerationRequest;
import com.almanara.edms.document.engine.service.DataFetcherService;
import com.almanara.edms.document.engine.service.DocumentDataResolver;
import com.almanara.edms.document.engine.service.DocumentEngineService;
import com.almanara.edms.document.generated.dto.GeneratedDocumentRequest;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.numbering.NumberingService;
import com.almanara.edms.document.selection.DocumentDataAccess;
import com.almanara.edms.document.selection.DocumentSelectionRepository;
import com.almanara.edms.document.selection.DocumentSelectionService;
import com.almanara.edms.document.signature.service.SignatureService;
import com.almanara.edms.document.template.entity.TemplateVersion;
import com.almanara.edms.document.template.repository.TemplateVersionRepository;
import com.almanara.edms.document.type.DocumentTypeRepository;
import com.almanara.edms.document.type.entity.DocumentType;
import com.almanara.edms.file.service.FileStorageService;
import com.almanara.edms.shipment.repository.ShipmentRepository;

import tools.jackson.databind.json.JsonMapper;

/**
 * Spec 011 T022: {@code generated_documents.bulk_generated} is server-owned. No request, CRUD update or mapper call
 * may set it, and a manually generated document stays {@code false}. The field is read by reflection so the tests
 * compile before {@code GeneratedDocument.bulkGenerated} exists (T023) and fail, not break the build, until then.
 *
 * <p>Coverage limit: the generate test calls {@code DocumentGenerationController#generateUnified} as a method; the
 * HTTP layer (routing, security filter, body binding) is not exercised.
 */
class GeneratedDocumentBulkGeneratedProtectionTest {

    private final GeneratedDocumentMapper mapper = Mappers.getMapper(GeneratedDocumentMapper.class);
    private final GeneratedDocumentRepository repository = mock(GeneratedDocumentRepository.class);
    private final DocumentTypeRepository types = mock(DocumentTypeRepository.class);
    private final TemplateVersionRepository templates = mock(TemplateVersionRepository.class);
    private final NumberingService numbering = mock(NumberingService.class);
    private final GeneratedDocumentService service = new GeneratedDocumentService(repository, mapper,
            mock(FileStorageService.class), mock(AuditLogService.class), numbering, types, templates,
            mock(DocumentDataResolver.class), mock(ShipmentRepository.class));

    private final UUID typeId = UUID.randomUUID();
    private final List<GeneratedDocument> saved = new ArrayList<>();

    @BeforeEach
    void setUp() {
        DocumentType type = mock(DocumentType.class);
        when(type.getId()).thenReturn(typeId);
        when(type.getCode()).thenReturn("INV");
        when(types.findById(typeId)).thenReturn(Optional.of(type));
        TemplateVersion template = mock(TemplateVersion.class);
        when(template.getId()).thenReturn(UUID.randomUUID());
        when(templates.findLatestPublishedVersionByDocumentTypeAndFormat(any(), any()))
                .thenReturn(Optional.of(template));
        when(numbering.generateNextNumber("INV")).thenReturn("INV-1");
        when(repository.save(any(GeneratedDocument.class))).thenAnswer(inv -> {
            GeneratedDocument d = inv.getArgument(0);
            if (d.getId() == null) {
                d.setId(UUID.randomUUID());
            }
            saved.add(d);
            return d;
        });
        when(repository.findById(any(UUID.class))).thenAnswer(inv -> {
            GeneratedDocument d = new GeneratedDocument();
            d.setTemplateVersion(template);
            return Optional.of(d);
        });
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    // ---------- request ----------

    @Test
    void theRequestHasNoBulkGeneratedComponent() {
        assertThat(Arrays.stream(GeneratedDocumentRequest.class.getRecordComponents()).map(c -> c.getName()))
                .doesNotContain("bulkGenerated", "bulk_generated");
    }

    @Test
    void aBulkGeneratedPropertyInTheRequestBodyIsIgnoredByTheProjectJsonMapper() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class))
                .withUserConfiguration(JacksonConfig.class)
                .run(context -> {
                    JsonMapper json = context.getBean(JsonMapper.class);
                    GeneratedDocumentRequest request = json.readValue(
                            "{\"documentTypeId\":\"" + typeId + "\",\"bulkGenerated\":true,\"bulk_generated\":true}",
                            GeneratedDocumentRequest.class);

                    // Observed project configuration: unknown properties are dropped, not rejected.
                    assertThat(request.documentTypeId()).isEqualTo(typeId);
                });
    }

    // ---------- mapper ----------

    @Test
    void theMapperExplicitlyIgnoresBulkGeneratedOnCreateAndUpdate() throws IOException {
        // MapStruct's @Mapping has class retention, so the declaration is checked in the source. The generated
        // implementation cannot tell an ignored target from an unmapped one, and the request has no such property.
        String source = Files.readString(Path.of(
                "src/main/java/com/almanara/edms/document/generated/GeneratedDocumentMapper.java"))
                .replaceAll("\\s+", " ");
        int toResponse = source.indexOf("GeneratedDocumentResponse toResponse(");
        int toEntity = source.indexOf("GeneratedDocument toEntity(");
        int update = source.indexOf("void updateEntityFromRequest(");
        String ignore = "@Mapping(target = \"bulkGenerated\", ignore = true)";

        assertThat(source.substring(toResponse, toEntity)).as("toEntity").contains(ignore);
        assertThat(source.substring(toEntity, update)).as("updateEntityFromRequest").contains(ignore);
    }

    // ---------- service ----------

    @Test
    void createLeavesTheDocumentNotBulkGenerated() {
        service.create(request());

        assertThat(saved).hasSize(1);
        assertThat(bulkGenerated(saved.get(0))).isFalse();
    }

    @Test
    void draftUpdateLeavesTheDocumentNotBulkGenerated() {
        GeneratedDocument draft = existingDraft();
        when(repository.findById(draft.getId())).thenReturn(Optional.of(draft));

        service.update(draft.getId(), request());

        assertThat(saved).containsExactly(draft);
        assertThat(bulkGenerated(draft)).isFalse();
    }

    // ---------- manual generate (controller method, not HTTP) ----------

    @Test
    void aManuallyGeneratedDocumentStaysNotBulkGenerated() {
        GeneratedDocumentService realService = spy(service);
        doReturn(null).when(realService).updateStatus(any(), any(), any());
        doReturn(1).when(realService).markGenerationQueued(any());
        DocumentGenerationController controller = new DocumentGenerationController(realService,
                mock(DocumentSelectionService.class), mock(OutboxMessagePublisher.class),
                mock(ApplicationEventPublisher.class), mock(DocumentEngineService.class),
                mock(SignatureService.class),
                new DocumentDataAccess(new DataFetcherService(), mock(DocumentSelectionRepository.class),
                        mock(GeneratedDocumentRepository.class), mock(DocumentDataResolver.class)));
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("tester", "n/a",
                List.of(new SimpleGrantedAuthority("DOCUMENT_GENERATE"))));

        controller.generateUnified(
                new UnifiedDocumentGenerationRequest(typeId, "EXCEL", List.of(), null, false, null, null));

        assertThat(saved).hasSize(1);
        assertThat(bulkGenerated(saved.get(0))).isFalse();
    }

    // ---------- helpers ----------

    private GeneratedDocumentRequest request() {
        return new GeneratedDocumentRequest(null, typeId, null, null, null, null, null, "PDF", Map.of(), null);
    }

    private GeneratedDocument existingDraft() {
        GeneratedDocument d = new GeneratedDocument();
        d.setId(UUID.randomUUID());
        DocumentType type = mock(DocumentType.class);
        when(type.getId()).thenReturn(typeId);
        d.setDocumentType(type);
        d.setStatus(GeneratedDocument.DocumentStatus.DRAFT);
        return d;
    }

    private static Field bulkGeneratedField() {
        try {
            Field f = GeneratedDocument.class.getDeclaredField("bulkGenerated");
            f.setAccessible(true);
            return f;
        } catch (NoSuchFieldException e) {
            throw new AssertionError("GeneratedDocument.bulkGenerated does not exist yet (T023)", e);
        }
    }

    private static boolean bulkGenerated(GeneratedDocument d) {
        try {
            return (boolean) bulkGeneratedField().get(d);
        } catch (IllegalAccessException e) {
            throw new AssertionError(e);
        }
    }
}
