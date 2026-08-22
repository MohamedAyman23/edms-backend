package com.almanara.edms.document.template;

import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.document.template.dto.DocumentTemplateRequest;
import com.almanara.edms.document.template.dto.DocumentTemplateResponse;
import com.almanara.edms.document.template.entity.DocumentTemplate;
import com.almanara.edms.document.type.DocumentTypeRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Set;
import java.util.UUID;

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
        // No direct references from other entities at this time.
        @Override
        protected boolean isReferencedElsewhere(UUID id) {
                return false;
        }

        // ==================== UNIQUENESS VALIDATION (active‑only) ====================

        private void validateDocumentType(UUID documentTypeId) {
                if (!documentTypeRepository.existsById(documentTypeId)) {
                        throw new ResourceNotFoundException("Document type not found: " + documentTypeId);
                }
        }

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

                validateDocumentType(request.documentTypeId());
                validateTemplateNameUniqueness(request.name(), request.documentTypeId(), null);

                DocumentTemplate entity = mapper.toEntity(request);
                entity.setTemplateVersion("1.0");
                DocumentTemplate saved = repository.save(entity);

                // Audit is handled by AuditAspect
                log.info("Document template created: {} ({})", saved.getName(), saved.getId());
                return mapper.toResponse(saved);
        }

        // ==================== UPDATE ====================

        @Override
        @Transactional
        public DocumentTemplateResponse update(UUID id, DocumentTemplateRequest request) {
                log.debug("Updating document template: {}", id);

                DocumentTemplate existing = getOrThrow(id);
                UUID currentDocTypeId = existing.getDocumentType().getId();
                UUID requestedDocTypeId = request.documentTypeId();

                if (!requestedDocTypeId.equals(currentDocTypeId)) {
                        validateDocumentType(requestedDocTypeId);
                }

                validateTemplateNameUniqueness(request.name(), requestedDocTypeId, id);

                mapper.updateEntityFromRequest(request, existing);
                existing.setTemplateVersion(bumpVersion(existing.getTemplateVersion()));

                DocumentTemplate saved = repository.save(existing);

                // Audit is handled by AuditAspect
                log.info("Document template updated: {} (version {})", saved.getName(), saved.getTemplateVersion());
                return mapper.toResponse(saved);
        }

        // ==================== DELETE (uses base implementation with reference guard)
        // ====================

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