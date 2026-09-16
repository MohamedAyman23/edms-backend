package com.almanara.edms.hr.position.service;

import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.common.service.SequenceNumberService;
import com.almanara.edms.hr.position.dto.PositionRequest;
import com.almanara.edms.hr.position.dto.PositionResponse;
import com.almanara.edms.hr.position.entity.Position;
import com.almanara.edms.hr.position.mapper.PositionMapper;
import com.almanara.edms.hr.position.repository.PositionRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class PositionService
        extends AbstractCrudService<Position, UUID, PositionResponse, PositionRequest> {

    /** Sequence key. In a multi-tenant world this becomes "position_code_" + tenantId. */
    private static final String CODE_SEQUENCE_KEY = "position_code";

    /** Code prefix + format for auto-generated values. e.g. POS-001 */
    private static final String CODE_PREFIX = "POS-";

    private final PositionRepository repository;
    private final PositionMapper mapper;
    private final SequenceNumberService sequenceNumberService;

    // ==================== AbstractCrudService hooks ====================

    @Override
    protected BaseRepository<Position, UUID> repository() {
        return repository;
    }

    @Override
    protected PositionMapper mapper() {
        return mapper;
    }

    @Override
    protected String entityName() {
        return "Position";
    }

    @Override
    protected Set<String> filterableFields() {
        return Set.of("code", "name", "grade");
    }

    @Override
    protected Set<String> searchableFields() {
        return Set.of("code", "name", "description");
    }

    @Override
    protected Set<String> sortableFields() {
        return Set.of("code", "name", "grade", "createdAt", "updatedAt");
    }

    // ==================== Create ====================

    @Override
    @Transactional
    public PositionResponse create(PositionRequest request) {
        String code = resolveCodeForCreate(request.code());

        Position entity = mapper.toEntity(request);
        entity.setCode(code);   // mapper ignores code on purpose (see PositionMapper)

        Position saved = repository.save(entity);
        log.info("Position created: code={}, name={}", saved.getCode(), saved.getName());
        return enrichOne(saved);
    }

    // ==================== Update ====================

    /**
     * Position code is IMMUTABLE once assigned — enforced declaratively by
     * PositionMapper, which declares
     * {@code @Mapping(target = "code", ignore = true)} on
     * updateEntityFromRequest. Whatever the request contains (including
     * null or a different code), the entity's existing code is preserved
     * by the mapper. No manual capture/restore needed here.
     */
    @Override
    @Transactional
    public PositionResponse update(UUID id, PositionRequest request) {
        Position existing = getOrThrow(id);
        mapper.updateEntityFromRequest(request, existing);
        Position saved = repository.save(existing);
        log.info("Position updated: code={}, name={}", saved.getCode(), saved.getName());
        return enrichOne(saved);
    }

    // ==================== Code resolution ====================

    /**
     * Returns the code to use on CREATE.
     *   - If the caller supplied one: trim it, verify uniqueness, return.
     *   - Otherwise: generate a sequential POS-NNN code, retrying if the
     *     sequence value collides with a manually-created code.
     */
    private String resolveCodeForCreate(String providedCode) {
        if (providedCode != null && !providedCode.isBlank()) {
            String trimmed = providedCode.trim();
            if (repository.existsByCode(trimmed)) {
                throw new DuplicateResourceException("Position code already exists: " + trimmed);
            }
            return trimmed;
        }

        for (int attempt = 0; attempt < 10; attempt++) {
            long seq = sequenceNumberService.getNextSequenceForKey(CODE_SEQUENCE_KEY);
            String generated = String.format("%s%03d", CODE_PREFIX, seq);
            if (!repository.existsByCode(generated)) {
                return generated;
            }
            log.warn("Generated code {} already exists — retrying with next sequence value", generated);
        }
        throw new IllegalStateException(
                "Could not generate a unique position code after 10 attempts. "
                        + "Consider changing the code prefix or migrating colliding rows.");
    }
}