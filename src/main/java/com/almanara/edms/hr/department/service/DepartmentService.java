package com.almanara.edms.hr.department.service;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.common.service.SequenceNumberService;
import com.almanara.edms.hr.department.dto.DepartmentRequest;
import com.almanara.edms.hr.department.dto.DepartmentResponse;
import com.almanara.edms.hr.department.entity.Department;
import com.almanara.edms.hr.department.mapper.DepartmentMapper;
import com.almanara.edms.hr.department.repository.DepartmentRepository;
import com.almanara.edms.hr.employee.repository.EmployeeRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class DepartmentService
        extends AbstractCrudService<Department, UUID, DepartmentResponse, DepartmentRequest> {

    /** Sequence key. In a multi-tenant world this becomes "department_code_" + tenantId. */
    private static final String CODE_SEQUENCE_KEY = "department_code";

    /** Code prefix + format for auto-generated values. e.g. DEPT-001 */
    private static final String CODE_PREFIX = "DEPT-";

    private final DepartmentRepository repository;
    private final DepartmentMapper mapper;
    private final EmployeeRepository employeeRepository;
    private final SequenceNumberService sequenceNumberService;

    // ==================== AbstractCrudService hooks ====================

    @Override
    protected BaseRepository<Department, UUID> repository() {
        return repository;
    }

    @Override
    protected DepartmentMapper mapper() {
        return mapper;
    }

    @Override
    protected String entityName() {
        return "Department";
    }

    @Override
    protected Set<String> filterableFields() {
        return Set.of("code", "name");
    }

    @Override
    protected Set<String> searchableFields() {
        return Set.of("code", "name", "description");
    }

    @Override
    protected Set<String> sortableFields() {
        return Set.of("code", "name", "createdAt", "updatedAt");
    }

    // ==================== N+1-safe enrichment ====================

    @Override
    protected List<DepartmentResponse> enrich(List<Department> departments) {
        if (departments.isEmpty()) {
            return List.of();
        }

        Set<UUID> managerIds = departments.stream()
                .map(department -> department.getManagerId())
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());

        Map<UUID, String> managerNames = managerIds.isEmpty()
                ? Map.of()
                : employeeRepository.findAllById(managerIds).stream()
                        .collect(Collectors.toMap(
                                employee -> employee.getId(),
                                e -> (e.getFirstName() + " " + e.getLastName()).trim()));

        return departments.stream()
                .map(d -> buildResponse(d, managerNames))
                .toList();
    }

    @Override
    protected DepartmentResponse enrichOne(Department entity) {
        return enrich(List.of(entity)).get(0);
    }

    private DepartmentResponse buildResponse(Department entity, Map<UUID, String> managerNames) {
        DepartmentResponse base = mapper.toResponse(entity);
        return new DepartmentResponse(
                base.id(), base.code(), base.name(), base.description(),
                base.managerId(),
                entity.getManagerId() != null ? managerNames.get(entity.getManagerId()) : null,
                base.active(), base.createdAt(), base.updatedAt(),
                base.createdBy(), base.updatedBy());
    }

    // ==================== Create ====================

    @Override
    @Transactional
    public DepartmentResponse create(DepartmentRequest request) {
        String code = resolveCodeForCreate(request.code());

        Department entity = mapper.toEntity(request);
        entity.setCode(code);   // mapper ignores code on purpose (see DepartmentMapper)

        Department saved = repository.save(entity);
        log.info("Department created: code={}, name={}", saved.getCode(), saved.getName());
        return enrichOne(saved);
    }

    // ==================== Update ====================

    /**
     * Department code is IMMUTABLE once assigned — enforced declaratively by
     * DepartmentMapper, which declares
     * {@code @Mapping(target = "code", ignore = true)} on
     * updateEntityFromRequest. Whatever the request contains (including
     * null or a different code), the entity's existing code is preserved
     * by the mapper. No manual capture/restore needed here.
     */
    @Override
    @Transactional
    public DepartmentResponse update(UUID id, DepartmentRequest request) {
        Department existing = getOrThrow(id);
        mapper.updateEntityFromRequest(request, existing);
        Department saved = repository.save(existing);
        log.info("Department updated: code={}, name={}", saved.getCode(), saved.getName());
        return enrichOne(saved);
    }

    // ==================== Code resolution ====================

    /**
     * Returns the code to use on CREATE.
     *   - If the caller supplied one: trim it, verify uniqueness, return.
     *   - Otherwise: generate a sequential DEPT-NNN code, retrying if the
     *     sequence value collides with a manually-created code.
     */
    private String resolveCodeForCreate(String providedCode) {
        if (providedCode != null && !providedCode.isBlank()) {
            String trimmed = providedCode.trim();
            if (repository.existsByCode(trimmed)) {
                throw new DuplicateResourceException("Department code already exists: " + trimmed);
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
                "Could not generate a unique department code after 10 attempts. "
                        + "Consider changing the code prefix or migrating colliding rows.");
    }
}