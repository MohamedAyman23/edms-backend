package com.almanara.edms.document.template.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mapstruct.factory.Mappers;

import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.document.engine.parser.ExcelTemplateAnalyzer;
import com.almanara.edms.document.engine.parser.WordTemplateAnalyzer;
import com.almanara.edms.document.engine.renderer.ExcelTemplateRenderer;
import com.almanara.edms.document.engine.renderer.WordFileTemplateRenderer;
import com.almanara.edms.document.engine.service.DataFetcherService;
import com.almanara.edms.document.engine.service.ExcelTemplateMetadataService;
import com.almanara.edms.document.engine.service.ExcelWorkbookService;
import com.almanara.edms.document.engine.service.SampleDataFactory;
import com.almanara.edms.document.engine.service.SignatureAnchorDetector;
import com.almanara.edms.document.signature.service.SignatureService;
import com.almanara.edms.document.template.dto.CreateTemplateWithVersionRequest;
import com.almanara.edms.document.template.dto.TemplateMappingRequest;
import com.almanara.edms.document.template.dto.TemplateRequest;
import com.almanara.edms.document.template.dto.TemplateVersionRequest;
import com.almanara.edms.document.template.entity.Template;
import com.almanara.edms.document.template.entity.TemplateVersion.SourceType;
import com.almanara.edms.document.template.mapper.TemplateMapper;
import com.almanara.edms.document.template.mapper.TemplateVersionMapper;
import com.almanara.edms.document.template.repository.TemplateRepository;
import com.almanara.edms.document.template.repository.TemplateVersionRepository;
import com.almanara.edms.document.type.DocumentTypeRepository;
import com.almanara.edms.document.type.entity.DocumentType;
import com.almanara.edms.file.service.FileStorageService;

import tools.jackson.databind.ObjectMapper;

/**
 * BR-030(b): the format and source-type rules apply on every creation path (create/update, create-with-version,
 * draft version, mapping), reject with a clear 400 before anything is saved or stored, and normalize the format.
 */
class TemplateCreationFormatRulesTest {

    private final UUID typeId = UUID.randomUUID();
    private final UUID templateId = UUID.randomUUID();
    private final String key = "templates/excel/" + typeId + "/t_" + UUID.randomUUID() + ".xlsx";

    private final TemplateRepository templates = mock(TemplateRepository.class);
    private final TemplateVersionRepository versions = mock(TemplateVersionRepository.class);
    private final DocumentTypeRepository types = mock(DocumentTypeRepository.class);
    private final FileStorageService storage = mock(FileStorageService.class);
    private final TemplateVersionMapper versionMapper = Mappers.getMapper(TemplateVersionMapper.class);
    private final TemplateService templateService = new TemplateService(templates,
            Mappers.getMapper(TemplateMapper.class), types, versions, versionMapper);
    private final TemplateVersionService versionService = new TemplateVersionService(versions, templates,
            versionMapper, mock(ObjectMapper.class), mock(DataFetcherService.class), mock(ExcelTemplateAnalyzer.class),
            mock(ExcelTemplateRenderer.class), mock(SampleDataFactory.class), storage,
            mock(WordFileTemplateRenderer.class));
    private final TemplateMappingService mappingService = new TemplateMappingService(mock(SignatureService.class),
            mock(SignatureAnchorDetector.class), mock(ExcelTemplateAnalyzer.class), mock(WordTemplateAnalyzer.class),
            mock(DataFetcherService.class), storage, templates, versions, versionMapper, types,
            new ExcelWorkbookService(), mock(ExcelTemplateMetadataService.class));
    private Template template;

    @BeforeEach
    void setUp() {
        DocumentType type = mock(DocumentType.class);
        when(type.getId()).thenReturn(typeId);
        when(type.getCode()).thenReturn("INV");
        when(types.findById(typeId)).thenReturn(Optional.of(type));
        template = new Template();
        template.setId(templateId);
        template.setDocumentType(type);
        template.setName("Invoice");
        template.setFormat("EXCEL");
        when(templates.findById(templateId)).thenReturn(Optional.of(template));
        when(templates.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(versions.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    // ------------------------------------------------------------ the rules themselves

    @ParameterizedTest
    @CsvSource({ "EXCEL,UPLOADED_EXCEL", "WORD,UPLOADED_WORD", "PDF,UPLOADED_EXCEL", "PDF,UPLOADED_WORD" })
    void validCombinationsAreAccepted(String format, SourceType sourceType) {
        assertThatCode(() -> TemplateFormatRules.requireSourceType(format, sourceType)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @CsvSource({ "EXCEL,UPLOADED_WORD", "WORD,UPLOADED_EXCEL", "EXCEL,DESIGNER", "WORD,DESIGNER", "PDF,DESIGNER",
            "EXCEL,UPLOADED_PDF", "WORD,UPLOADED_PDF", "PDF,UPLOADED_PDF" })
    void invalidCombinationsAreRejectedWithAClearMessage(String format, SourceType sourceType) {
        assertThatThrownBy(() -> TemplateFormatRules.requireSourceType(format, sourceType))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("UPLOADED_");
    }

    @ParameterizedTest
    @CsvSource({ "pdf,PDF", "Excel,EXCEL", "WORD,WORD", "wOrD,WORD" })
    void aFormatIsAcceptedInAnyCaseAndNormalizedToUpperCase(String input, String expected) {
        assertThat(TemplateFormatRules.normalizeFormat(input)).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = { "XLSX", "docx", "", "  ", "PDF ", "HTML" })
    void anUnknownOrBlankFormatIsA400WithoutEchoingTheInput(String input) {
        assertThatThrownBy(() -> TemplateFormatRules.normalizeFormat(input)).isInstanceOf(BadRequestException.class)
                .satisfies(e -> assertThat(e.getMessage()).contains("PDF, EXCEL").doesNotContain("XLSX").doesNotContain("HTML"));
    }

    @Test
    void aNullFormatIsA400() {
        assertThatThrownBy(() -> TemplateFormatRules.normalizeFormat(null)).isInstanceOf(BadRequestException.class);
    }

    // ------------------------------------------------------------ TemplateService.createWithVersion

    @Test
    void createWithVersionNormalizesTheFormat() {
        var response = templateService.createWithVersion(new CreateTemplateWithVersionRequest(typeId, "Tpl", "excel",
                SourceType.UPLOADED_EXCEL, null, key));

        assertThat(response.template().format()).isEqualTo("EXCEL");
        verify(templates).existsByDocumentTypeIdAndFormat(typeId, "EXCEL");
    }

    @ParameterizedTest
    @CsvSource({ "EXCEL,UPLOADED_WORD", "WORD,UPLOADED_EXCEL", "EXCEL,DESIGNER", "PDF,DESIGNER", "PDF,UPLOADED_PDF",
            "XLSX,UPLOADED_EXCEL" })
    void createWithVersionRejectsInvalidRulesBeforeAnythingIsSaved(String format, SourceType sourceType) {
        assertThatThrownBy(() -> templateService.createWithVersion(
                new CreateTemplateWithVersionRequest(typeId, "Tpl", format, sourceType, "{\"elements\":[]}", key)))
                .isInstanceOf(BadRequestException.class);

        verify(templates, never()).save(any());
        verify(versions, never()).save(any());
    }

    // ------------------------------------------------------------ TemplateService.create / update

    @Test
    void createNormalizesTheFormat() {
        var response = templateService.create(new TemplateRequest(typeId, "Tpl", "word"));

        assertThat(response.format()).isEqualTo("WORD");
        verify(templates).existsByDocumentTypeIdAndFormat(typeId, "WORD");
    }

    @Test
    void createRejectsAnUnknownFormatBeforeSaving() {
        assertThatThrownBy(() -> templateService.create(new TemplateRequest(typeId, "Tpl", "XLSX")))
                .isInstanceOf(BadRequestException.class);

        verify(templates, never()).save(any());
    }

    @Test
    void updateTreatsALowerCaseFormatAsTheSameFormatAndRejectsAnUnknownOne() {
        when(versions.existsByTemplateId(templateId)).thenReturn(true);

        var response = templateService.update(templateId, new TemplateRequest(typeId, "Renamed", "excel"));

        assertThat(response.format()).isEqualTo("EXCEL"); // no "format changed" conflict
        assertThatThrownBy(() -> templateService.update(templateId, new TemplateRequest(typeId, "Renamed", "XLSX")))
                .isInstanceOf(BadRequestException.class);
    }

    // ------------------------------------------------------------ TemplateVersionService.createDraft

    @ParameterizedTest
    @CsvSource({ "EXCEL,UPLOADED_WORD", "WORD,UPLOADED_EXCEL", "EXCEL,DESIGNER", "WORD,DESIGNER", "PDF,UPLOADED_PDF" })
    void createDraftRejectsInvalidRulesBeforeAnythingIsSaved(String format, SourceType sourceType) {
        template.setFormat(format);

        assertThatThrownBy(() -> versionService.createDraft(templateId, new TemplateVersionRequest(sourceType,
                "{\"elements\":[]}", key))).isInstanceOf(BadRequestException.class);

        verify(versions, never()).save(any());
    }

    @ParameterizedTest
    @CsvSource({ "EXCEL,UPLOADED_EXCEL", "WORD,UPLOADED_WORD", "PDF,UPLOADED_EXCEL", "PDF,UPLOADED_WORD" })
    void createDraftAcceptsTheValidCombinations(String format, SourceType sourceType) {
        template.setFormat(format);

        versionService.createDraft(templateId, new TemplateVersionRequest(sourceType, null, key));

        verify(versions).save(any());
    }

    // ------------------------------------------------------------ TemplateMappingService.createFromMapping

    @ParameterizedTest
    @CsvSource({ "EXCEL,WORD", "WORD,EXCEL", "EXCEL,XLSX", "WORD,docx" })
    void createFromMappingRejectsInvalidRulesBeforeAnyStorageCall(String type, String format) {
        assertThatThrownBy(() -> mappingService.createFromMapping(request(type, format)))
                .isInstanceOf(BadRequestException.class);

        verifyNoInteractions(storage);
        verify(templates, never()).save(any());
        verify(versions, never()).save(any());
    }

    private TemplateMappingRequest request(String type, String format) {
        return new TemplateMappingRequest("templates/_tmp-analysis/x/" + UUID.randomUUID() + ".xlsx", type, "Tpl",
                typeId, format, null, null, null, null, null, null, null);
    }
}
