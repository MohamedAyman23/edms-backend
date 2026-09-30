package com.almanara.edms.hr.employee.service;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.common.service.SequenceNumberService;
import com.almanara.edms.hr.department.repository.DepartmentRepository;
import com.almanara.edms.hr.employee.dto.EmployeeRequest;
import com.almanara.edms.hr.employee.dto.EmployeeResponse;
import com.almanara.edms.hr.employee.entity.Employee;
import com.almanara.edms.hr.employee.mapper.EmployeeMapper;
import com.almanara.edms.hr.employee.repository.EmployeeRepository;
import com.almanara.edms.hr.position.repository.PositionRepository;
import com.almanara.edms.security.entity.Role;
import com.almanara.edms.security.entity.User;
import com.almanara.edms.security.repository.RoleRepository;
import com.almanara.edms.security.repository.UserRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class EmployeeService
        extends AbstractCrudService<Employee, UUID, EmployeeResponse, EmployeeRequest> {

    /** Sequence key. In a multi-tenant world this becomes "employee_code_" + tenantId. */
    private static final String CODE_SEQUENCE_KEY = "employee_code";

    /** Code prefix for auto-generated values. e.g. EMP-001 */
    private static final String CODE_PREFIX = "EMP-";

    private final EmployeeRepository repository;
    private final EmployeeMapper mapper;
    private final DepartmentRepository departmentRepository;
    private final PositionRepository positionRepository;
    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final PasswordEncoder passwordEncoder;
    private final SequenceNumberService sequenceNumberService;

    @Override
    protected BaseRepository<Employee, UUID> repository() {
        return repository;
    }

    @Override
    protected EmployeeMapper mapper() {
        return mapper;
    }

    @Override
    protected String entityName() {
        return "Employee";
    }

    @Override
    protected Set<String> filterableFields() {
        return Set.of("employeeCode", "departmentId", "positionId", "status", "employmentType");
    }

    @Override
    protected Set<String> searchableFields() {
        // National ID is only searchable for callers who may see it; otherwise a
        // search would confirm whose ID it is.
        return canReadSensitive()
                ? Set.of("employeeCode", "firstName", "lastName", "email", "phone", "nationalId")
                : Set.of("employeeCode", "firstName", "lastName", "email", "phone");
    }

    @Override
    protected Set<String> sortableFields() {
        return Set.of("employeeCode", "firstName", "lastName", "hireDate",
                "createdAt", "updatedAt");
    }

    // ==================== N+1-safe enrichment ====================
    // A size=20 page triggers 4 TOTAL queries (dept, position, manager,
    // user), not 4×20. The IDs are collected once, fetched in bulk via
    // IN, then joined in-memory.

    @Override
    protected List<EmployeeResponse> enrich(List<Employee> employees) {
        if (employees.isEmpty()) {
            return List.of();
        }

        Set<UUID> departmentIds = employees.stream()
                .map(employee -> employee.getDepartmentId()).filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Set<UUID> positionIds = employees.stream()
                .map(employee -> employee.getPositionId()).filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Set<UUID> managerIds = employees.stream()
                .map(employee -> employee.getManagerId()).filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Set<UUID> userIds = employees.stream()
                .map(employee -> employee.getUserId()).filter(Objects::nonNull)
                .collect(Collectors.toSet());

        Map<UUID, String> departmentNames = departmentIds.isEmpty()
                ? Map.of()
                : departmentRepository.findAllById(departmentIds).stream()
                        .collect(
                                Collectors.toMap(department -> department.getId(), department -> department.getName()));

        Map<UUID, String> positionNames = positionIds.isEmpty()
                ? Map.of()
                : positionRepository.findAllById(positionIds).stream()
                        .collect(Collectors.toMap(position -> position.getId(), position -> position.getName()));

        Map<UUID, String> managerNames = managerIds.isEmpty()
                ? Map.of()
                : repository.findAllById(managerIds).stream()
                        .collect(Collectors.toMap(
                                e -> e.getId(),
                                e -> (e.getFirstName() + " " + e.getLastName()).trim()));

        Map<UUID, String> usernames = userIds.isEmpty()
                ? Map.of()
                : userRepository.findAllById(userIds).stream()
                        .collect(Collectors.toMap(user -> user.getId(), user -> user.getUsername()));

        return employees.stream()
                .map(e -> buildResponse(e, departmentNames, positionNames, managerNames, usernames))
                .toList();
    }

    @Override
    protected EmployeeResponse enrichOne(Employee entity) {
        return enrich(List.of(entity)).get(0);
    }

    // ==================== Sensitive HR fields ====================

    /** Gates base salary, national ID, bank name/account and social insurance number. */
    public static final String SENSITIVE_AUTHORITY = "EMPLOYEE_SENSITIVE_READ";

    static boolean canReadSensitive() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getAuthorities().stream()
                .anyMatch(a -> SENSITIVE_AUTHORITY.equals(a.getAuthority()));
    }

    private EmployeeResponse buildResponse(
            Employee e,
            Map<UUID, String> departmentNames,
            Map<UUID, String> positionNames,
            Map<UUID, String> managerNames,
            Map<UUID, String> usernames) {

        EmployeeResponse base = mapper.toResponse(e);
        // Without EMPLOYEE_SENSITIVE_READ these are null, and @JsonInclude(NON_NULL)
        // on EmployeeResponse leaves them out of the JSON entirely.
        boolean sensitive = canReadSensitive();
        return new EmployeeResponse(
                base.id(), base.employeeCode(),
                base.firstName(), base.lastName(), base.fullNameAr(), sensitive ? base.nationalId() : null,
                base.dateOfBirth(), base.gender(), base.nationality(), base.maritalStatus(),
                base.phone(), base.email(), base.address(),
                base.emergencyContactName(), base.emergencyContactPhone(),
                base.hireDate(), base.employmentType(), base.contractEndDate(), base.probationEndDate(),
                base.departmentId(),
                e.getDepartmentId() != null ? departmentNames.get(e.getDepartmentId()) : null,
                base.positionId(),
                e.getPositionId() != null ? positionNames.get(e.getPositionId()) : null,
                base.managerId(),
                e.getManagerId() != null ? managerNames.get(e.getManagerId()) : null,
                base.workLocation(),
                sensitive ? base.baseSalary() : null, base.salaryCurrency(),
                sensitive ? base.bankName() : null,
                sensitive ? base.bankAccount() : null,
                sensitive ? base.socialInsuranceNumber() : null,
                base.userId(),
                e.getUserId() != null ? usernames.get(e.getUserId()) : null,
                base.status(), base.terminationDate(), base.terminationReason(),
                base.active(), base.createdAt(), base.updatedAt(),
                base.createdBy(), base.updatedBy());
    }

    // ==================== Create ====================

    @Override
    @Transactional
    public EmployeeResponse create(EmployeeRequest request) {
        log.debug("Creating employee: {} {}", request.firstName(), request.lastName());

        if (request.nationalId() != null && !request.nationalId().isBlank()
                && repository.existsByNationalId(request.nationalId())) {
            throw new DuplicateResourceException(
                    "National ID already exists: " + request.nationalId());
        }

        Employee entity = mapper.toEntity(request);

        // Resolve the code BEFORE persisting: user-provided if present,
        // otherwise a sequential EMP-NNN. See resolveCodeForCreate().
        entity.setEmployeeCode(resolveCodeForCreate(request.employeeCode()));

        if (entity.getEmploymentType() == null)
            entity.setEmploymentType("FULL_TIME");
        if (entity.getSalaryCurrency() == null)
            entity.setSalaryCurrency("EGP");
        if (request.status() != null && !request.status().isBlank()) {
            entity.setStatus(Employee.EmployeeStatus.valueOf(request.status().toUpperCase()));
        }

        if (Boolean.TRUE.equals(request.createLogin())) {
            User user = createLinkedUser(entity, request);
            entity.setUserId(user.getId());
        }

        Employee saved = repository.save(entity);
        log.info("Employee created: code={}, id={}, hasLogin={}",
                saved.getEmployeeCode(), saved.getId(), saved.getUserId() != null);

        return enrichOne(saved);
    }

    // ==================== Update ====================

    /**
     * employeeCode is IMMUTABLE once assigned — enforced declaratively by
     * EmployeeMapper via
     * {@code @Mapping(target = "employeeCode", ignore = true)} on
     * updateEntityFromRequest. Whatever the request contains (including
     * null or a different code), the entity's existing code is preserved
     * by the mapper. No manual capture/restore needed here.
     *
     * userId is also ignored by the mapper — login linkage is managed by
     * createLinkedUser() at create time, not by a general-purpose update.
     */
    @Override
    @Transactional
    public EmployeeResponse update(UUID id, EmployeeRequest request) {
        Employee existing = getOrThrow(id);

        if (request.nationalId() != null && !request.nationalId().isBlank()
                && !request.nationalId().equals(existing.getNationalId())
                && repository.existsByNationalId(request.nationalId())) {
            throw new DuplicateResourceException(
                    "National ID already exists: " + request.nationalId());
        }

        // Callers who can't see the sensitive fields receive them as absent, so a
        // normal edit would send them back empty; keep the stored values instead.
        boolean sensitive = canReadSensitive();
        var keptSalary = existing.getBaseSalary();
        String keptNationalId = existing.getNationalId();
        String keptBankName = existing.getBankName();
        String keptBankAccount = existing.getBankAccount();
        String keptSocialInsurance = existing.getSocialInsuranceNumber();

        mapper.updateEntityFromRequest(request, existing);

        if (!sensitive) {
            existing.setBaseSalary(keptSalary);
            existing.setNationalId(keptNationalId);
            existing.setBankName(keptBankName);
            existing.setBankAccount(keptBankAccount);
            existing.setSocialInsuranceNumber(keptSocialInsurance);
        }

        if (request.status() != null && !request.status().isBlank()) {
            existing.setStatus(Employee.EmployeeStatus.valueOf(request.status().toUpperCase()));
        }

        if (existing.getStatus() == Employee.EmployeeStatus.TERMINATED
                && existing.getUserId() != null) {
            userRepository.findById(existing.getUserId()).ifPresent(u -> {
                u.setActive(false);
                u.setEnabled(false);
                userRepository.save(u);
                log.info("Deactivated linked user {} for terminated employee {}",
                        u.getUsername(), existing.getEmployeeCode());
            });
        }

        Employee saved = repository.save(existing);
        return enrichOne(saved);
    }

    // ==================== Terminate ====================

    @Transactional
    public EmployeeResponse terminate(UUID id, LocalDate terminationDate, String reason) {
        Employee employee = getOrThrow(id);

        if (employee.getStatus() == Employee.EmployeeStatus.TERMINATED) {
            throw new IllegalStateException("Employee is already terminated: " + employee.getEmployeeCode());
        }

        employee.setStatus(Employee.EmployeeStatus.TERMINATED);
        employee.setTerminationDate(terminationDate != null ? terminationDate : LocalDate.now());
        employee.setTerminationReason(reason);

        if (employee.getUserId() != null) {
            userRepository.findById(employee.getUserId()).ifPresent(u -> {
                u.setActive(false);
                u.setEnabled(false);
                userRepository.save(u);
                log.info("Deactivated linked user {} for terminated employee {}",
                        u.getUsername(), employee.getEmployeeCode());
            });
        }

        Employee saved = repository.save(employee);
        log.info("Employee terminated: code={}, date={}", saved.getEmployeeCode(), saved.getTerminationDate());
        return enrichOne(saved);
    }

    // ==================== Delete override ====================

    @Override
    @Transactional
    public void delete(UUID id) {
        throw new UnsupportedOperationException(
                "Employees cannot be deleted. Use terminate() to end employment; "
                        + "the row must remain for audit and historical document generation.");
    }

    // ==================== Helpers ====================

    /**
     * Returns the code to use on CREATE.
     *   - If the caller supplied one: trim it, verify uniqueness, return.
     *   - Otherwise: generate a sequential EMP-NNN code, retrying if the
     *     sequence value collides with a manually-created code (rare, but
     *     possible when a user picked EMP-005 by hand before the counter
     *     reached it).
     *
     * On UPDATE the code is never re-resolved — it's immutable, enforced
     * declaratively by EmployeeMapper.
     */
    private String resolveCodeForCreate(String providedCode) {
        if (providedCode != null && !providedCode.isBlank()) {
            String trimmed = providedCode.trim();
            if (repository.existsByEmployeeCode(trimmed)) {
                throw new DuplicateResourceException("Employee code already exists: " + trimmed);
            }
            return trimmed;
        }

        for (int attempt = 0; attempt < 10; attempt++) {
            long seq = sequenceNumberService.getNextSequenceForKey(CODE_SEQUENCE_KEY);
            String generated = String.format("%s%03d", CODE_PREFIX, seq);
            if (!repository.existsByEmployeeCode(generated)) {
                return generated;
            }
            log.warn("Generated code {} already exists — retrying with next sequence value", generated);
        }
        throw new IllegalStateException(
                "Could not generate a unique employee code after 10 attempts. "
                        + "Consider changing the code prefix or migrating colliding rows.");
    }

    private User createLinkedUser(Employee employee, EmployeeRequest request) {
        if (request.loginUsername() == null || request.loginUsername().isBlank()) {
            throw new IllegalArgumentException(
                    "loginUsername is required when createLogin=true");
        }
        if (userRepository.existsByUsername(request.loginUsername())) {
            throw new DuplicateResourceException("Username already exists: " + request.loginUsername());
        }

        String email = request.loginEmail() != null && !request.loginEmail().isBlank()
                ? request.loginEmail()
                : request.email();

        if (email != null && !email.isBlank() && userRepository.existsByEmail(email)) {
            throw new DuplicateResourceException("Email already exists: " + email);
        }

        String tempPassword = UUID.randomUUID().toString().substring(0, 12);

        User user = new User();
        user.setUsername(request.loginUsername().toLowerCase());
        user.setEmail(email);
        user.setFullName(request.firstName() + " " + request.lastName());
        user.setPasswordHash(passwordEncoder.encode(tempPassword));

        if (request.roleIds() != null && !request.roleIds().isEmpty()) {
            Set<Role> roles = new HashSet<>(roleRepository.findAllById(request.roleIds()));
            if (roles.size() != request.roleIds().size()) {
                throw new ResourceNotFoundException("One or more role IDs not found");
            }
            user.setRoles(roles);
        }

        User saved = userRepository.save(user);
        log.info("Linked user created: username={}, employee={}",
                saved.getUsername(), employee.getEmployeeCode());
        return saved;
    }
}