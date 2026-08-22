package com.almanara.edms.document.template;

import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.document.template.dto.DocumentTemplateRequest;
import com.almanara.edms.document.template.dto.DocumentTemplateResponse;
import com.almanara.edms.document.template.entity.DocumentTemplate;
import com.almanara.edms.document.type.DocumentTypeRepository;
import com.almanara.edms.document.type.entity.DocumentType;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class DocumentTemplateService
                extends AbstractCrudService<DocumentTemplate, UUID, DocumentTemplateResponse, DocumentTemplateRequest> {

        private final DocumentTemplateRepository repository;
        private final DocumentTemplateMapper mapper;
        private final DocumentTypeRepository documentTypeRepository;

        // ==================== BASE CLASS OVERRIDES ====================

        @Override
        protected BaseRepository<DocumentTemplate, UUID> repository() {
                return repository;
        }

        @Override
        protected DocumentTemplateMapper mapper() {
                return mapper;
        }

        @Override
        protected String entityName() {
                return "DocumentTemplate";
        }

        @Override
        protected Set<String> filterableFields() {
                return Set.of("name", "documentType.id");
        }

        @Override
        protected Set<String> searchableFields() {
                return Set.of("name", "description");
        }

        @Override
        protected Set<String> sortableFields() {
                return Set.of("name", "documentType.id", "templateVersion", "createdAt", "updatedAt");
        }

        // ==================== REFERENCE GUARD ====================
        @Override
        protected boolean isReferencedElsewhere(UUID id) {
                return false;
        }

        // ==================== UNIQUENESS VALIDATION ====================

        private void validateTemplateNameUniqueness(String name, UUID documentTypeId, UUID excludeId) {
                if (name == null || name.isBlank() || documentTypeId == null)
                        return;

                boolean exists = (excludeId == null)
                                ? repository.existsActiveByNameAndDocumentType(name, documentTypeId)
                                : repository.existsActiveByNameAndDocumentTypeExcludingId(name, documentTypeId,
                                                excludeId);

                if (exists) {
                        throw new DuplicateResourceException(
                                        "Template name already exists for this document type: " + name);
                }
        }

        // ==================== CREATE ====================

        @Override
        @Transactional
        public DocumentTemplateResponse create(DocumentTemplateRequest request) {
                log.debug("Creating document template: {}", request.name());

                // 1. Validate document type exists and fetch managed entity
                DocumentType documentType = documentTypeRepository.findById(request.documentTypeId())
                                .orElseThrow(() -> new ResourceNotFoundException(
                                                "Document type not found: " + request.documentTypeId()));

                // 2. Validate template name uniqueness (active only)
                validateTemplateNameUniqueness(request.name(), request.documentTypeId(), null);

                // 3. Map request to entity (documentType is ignored)
                DocumentTemplate entity = mapper.toEntity(request);
                entity.setDocumentType(documentType); // <-- SET MANAGED ENTITY
                entity.setTemplateVersion("1.0");

                // 4. Save
                DocumentTemplate saved = repository.save(entity);

                log.info("Document template created: {} ({})", saved.getName(), saved.getId());
                return mapper.toResponse(saved);
        }

        // ==================== UPDATE ====================

        @Override
        @Transactional
        public DocumentTemplateResponse update(UUID id, DocumentTemplateRequest request) {
                log.debug("Updating document template: {}", id);

                DocumentTemplate existing = getOrThrow(id);

                // 1. Validate document type exists and fetch managed entity
                DocumentType documentType = documentTypeRepository.findById(request.documentTypeId())
                                .orElseThrow(() -> new ResourceNotFoundException(
                                                "Document type not found: " + request.documentTypeId()));

                // 2. If document type changed, validate uniqueness for the new type
                UUID currentDocTypeId = existing.getDocumentType().getId();
                UUID requestedDocTypeId = request.documentTypeId();
                if (!requestedDocTypeId.equals(currentDocTypeId)) {
                        // Validate uniqueness for the new type (excluding current template)
                        validateTemplateNameUniqueness(request.name(), requestedDocTypeId, id);
                }

                // 3. Map request to existing entity (documentType is ignored)
                mapper.updateEntityFromRequest(request, existing);
                existing.setDocumentType(documentType); // <-- SET MANAGED ENTITY
                existing.setTemplateVersion(bumpVersion(existing.getTemplateVersion()));

                // 4. Save
                DocumentTemplate saved = repository.save(existing);

                log.info("Document template updated: {} (version {})", saved.getName(), saved.getTemplateVersion());
                return mapper.toResponse(saved);
        }

        // ==================== DELETE ====================

        @Override
        @Transactional
        public void delete(UUID id) {
                log.debug("Soft-deleting document template: {}", id);
                DocumentTemplate template = getOrThrow(id);
                super.delete(id);
                log.info("Document template soft-deleted successfully: {}", template.getName());
        }

        // ==================== VERSIONING ====================

        private String bumpVersion(String version) {
                if (version == null || version.isBlank())
                        return "1.1";
                try {
                        String[] parts = version.split("\\.");
                        int major = Integer.parseInt(parts[0]);
                        int minor = parts.length > 1 ? Integer.parseInt(parts[1]) + 1 : 1;
                        return major + "." + minor;
                } catch (NumberFormatException e) {
                        log.warn("Invalid template version '{}'. Falling back to 1.1", version);
                        return "1.1";
                }
        }
}