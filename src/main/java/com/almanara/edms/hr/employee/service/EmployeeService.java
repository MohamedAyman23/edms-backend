package com.almanara.edms.hr.employee.service;

import java.security.SecureRandom;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.almanara.edms.common.exception.ConflictException;
import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.exception.BadRequestException;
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
import com.almanara.edms.security.service.LastAdministratorGuard;
import com.almanara.edms.security.service.PermissionGrantGuard;
import com.almanara.edms.security.service.RoleService;
import com.almanara.edms.security.service.SessionRevocationService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class EmployeeService
        extends AbstractCrudService<Employee, UUID, EmployeeResponse, EmployeeRequest> {

    /**
     * Sequence key. In a multi-tenant world this becomes "employee_code_" +
     * tenantId.
     */
    private static final String CODE_SEQUENCE_KEY = "employee_code";

    /** Code prefix for auto-generated values. e.g. EMP-001 */
    private static final String CODE_PREFIX = "EMP-";

    /**
     * System-level permissions that must never be granted through the
     * employee-onboarding flow, regardless of how a role is configured.
     * Code-level invariant — cannot be defeated by DB edits to roles.hr_assignable.
     * The same list as RoleService, so the two checks cannot drift apart.
     */
    private static final Set<String> NEVER_ONBOARDABLE_PERMISSIONS = RoleService.NEVER_ONBOARDABLE_PERMISSIONS;

    private final EmployeeRepository repository;
    private final EmployeeMapper mapper;
    private final DepartmentRepository departmentRepository;
    private final PositionRepository positionRepository;
    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final PasswordEncoder passwordEncoder;
    private final SequenceNumberService sequenceNumberService;
    private final SessionRevocationService sessionRevocationService;
    private final AuditLogService auditLogService;

    // ==================== AbstractCrudService plumbing ====================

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
                        .collect(Collectors.toMap(
                                department -> department.getId(),
                                department -> department.getName()));

        Map<UUID, String> positionNames = positionIds.isEmpty()
                ? Map.of()
                : positionRepository.findAllById(positionIds).stream()
                        .collect(Collectors.toMap(
                                position -> position.getId(),
                                position -> position.getName()));

        Map<UUID, String> managerNames = managerIds.isEmpty()
                ? Map.of()
                : repository.findAllById(managerIds).stream()
                        .collect(Collectors.toMap(
                                employee -> employee.getId(),
                                e -> (e.getFirstName() + " " + e.getLastName()).trim()));

        Map<UUID, String> usernames = userIds.isEmpty()
                ? Map.of()
                : userRepository.findAllById(userIds).stream()
                        .collect(Collectors.toMap(
                                user -> user.getId(),
                                user -> user.getUsername()));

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
        // otherwise a sequential EMP-NNN.
        entity.setEmployeeCode(resolveCodeForCreate(request.employeeCode()));

        if (entity.getEmploymentType() == null)
            entity.setEmploymentType("FULL_TIME");
        if (entity.getSalaryCurrency() == null)
            entity.setSalaryCurrency("EGP");
        if (request.status() != null && !request.status().isBlank()) {
            entity.setStatus(parseStatus(request.status()));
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
            existing.setStatus(parseStatus(request.status()));
        }

        if (existing.getStatus() == Employee.EmployeeStatus.TERMINATED
                && existing.getUserId() != null) {
            // S2: terminating the employee must not deactivate the last active administrator
            LastAdministratorGuard.assertNotLastActiveAdministrator(userRepository, roleRepository,
                    existing.getUserId());
            userRepository.findById(existing.getUserId()).ifPresent(u -> {
                u.setActive(false);
                u.setEnabled(false);
                userRepository.save(u);
                // Revoke refresh tokens too, so a later re-enable cannot resurrect old sessions.
                sessionRevocationService.revokeAllSessions(u.getId());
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
            throw new ConflictException("Employee is already terminated: "
                    + employee.getEmployeeCode());
        }

        Employee.EmployeeStatus previousStatus = employee.getStatus();
        if (employee.getUserId() != null) {
            // S2: before any change, so a refusal leaves the employee untouched
            LastAdministratorGuard.assertNotLastActiveAdministrator(userRepository, roleRepository,
                    employee.getUserId());
        }
        employee.setStatus(Employee.EmployeeStatus.TERMINATED);
        employee.setTerminationDate(terminationDate != null ? terminationDate : LocalDate.now());
        employee.setTerminationReason(reason);

        if (employee.getUserId() != null) {
            userRepository.findById(employee.getUserId()).ifPresent(u -> {
                u.setActive(false);
                u.setEnabled(false);
                userRepository.save(u);
                // Revoke refresh tokens too, so a later re-enable cannot resurrect old sessions.
                sessionRevocationService.revokeAllSessions(u.getId());
                log.info("Deactivated linked user {} for terminated employee {}",
                        u.getUsername(), employee.getEmployeeCode());
            });
        }

        Employee saved = repository.save(employee);
        // Not a CRUD method, so the audit aspect does not see it; LinkedHashMap because the reason may be null.
        Map<String, Object> termination = new LinkedHashMap<>();
        termination.put("terminationDate", saved.getTerminationDate());
        termination.put("terminationReason", saved.getTerminationReason());
        auditLogService.logAction("Employee", saved.getId().toString(), "TERMINATE",
                previousStatus == null ? null : previousStatus.name(), termination);
        log.info("Employee terminated: code={}, date={}",
                saved.getEmployeeCode(), saved.getTerminationDate());
        return enrichOne(saved);
    }

    // ==================== Delete override ====================

    @Override
    @Transactional
    public void delete(UUID id) {
        getOrThrow(id); // an unknown employee is a 404 like any other resource; a known one is refused (E2E-F7)
        throw new ConflictException(
                "Employees cannot be deleted. Use terminate to end employment; "
                        + "the record must remain for audit and historical document generation.");
    }

    // ==================== Helpers ====================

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
            log.warn("Generated code {} already exists — retrying with next sequence value",
                    generated);
        }
        throw new ConflictException(
                "Could not generate a unique employee code after 10 attempts. "
                        + "Consider changing the code prefix or migrating colliding rows.");
    }

    // ==================== Linked-user creation ====================

    private User createLinkedUser(Employee employee, EmployeeRequest request) {
        // AUTH-09 fix, layer 2: validate the role grant before creating the user.
        assertCanAssignRoles(request.roleIds());

        if (request.loginUsername() == null || request.loginUsername().isBlank()) {
            throw new BadRequestException(
                    "loginUsername is required when createLogin=true");
        }
        if (userRepository.existsByUsername(request.loginUsername())) {
            throw new DuplicateResourceException(
                    "Username already exists: " + request.loginUsername());
        }

        // AUTH-09 fix, layer 4: derive the login email from the HR record,
        // never from the caller-supplied loginEmail field. The HR record's
        // address is the one an admin actually vetted.
        String email = request.email();
        if (email == null || email.isBlank()) {
            throw new BadRequestException(
                    "Employee email is required when createLogin=true");
        }
        if (userRepository.existsByEmail(email)) {
            throw new DuplicateResourceException("Email already exists: " + email);
        }

        User user = new User();
        user.setUsername(request.loginUsername().toLowerCase());
        user.setEmail(email);
        user.setFullName(request.firstName() + " " + request.lastName());

        // AUTH-09 fix, layer 4: no usable credential. users.password_hash is NOT NULL, so store the hash
        // of a random secret nobody ever sees. The employee sets a real password through the existing
        // password-reset flow (POST /api/v1/auth/forgot-password -> emailed link -> /reset-password),
        // which is sent to the HR-record email above.
        user.setPasswordHash(passwordEncoder.encode(unusablePassword()));
        user.setEnabled(true);
        user.setActive(true);
        user.setAccountNonLocked(true);

        if (request.roleIds() != null && !request.roleIds().isEmpty()) {
            List<Role> roles = roleRepository.findAllById(request.roleIds()).stream()
                    .filter(role -> role.isActive())
                    .toList();
            if (roles.size() != request.roleIds().size()) {
                throw new ResourceNotFoundException("One or more role IDs not found");
            }
            user.setRoles(new HashSet<>(roles));
        }

        User saved = userRepository.save(user);
        log.info("Linked user created (pending activation): username={}, employee={}",
                saved.getUsername(), employee.getEmployeeCode());
        return saved;
    }

    /** 256 random bits (64 hex chars, within BCrypt's 72-byte limit). Never stored or returned in clear. */
    private static String unusablePassword() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    /**
     * The caller may only grant roles that:
     * 1. are flagged hr_assignable = true in the DB,
     * 2. have at least one configured permission (an empty role is treated
     * as unconfigured and refused — fixes the vacuous-pass hole),
     * 3. do not carry any permission from NEVER_ONBOARDABLE_PERMISSIONS
     * (code-level invariant, defence-in-depth against DB tampering),
     * 4. contain only permissions the caller themselves possesses
     * ("can't grant what you don't have").
     *
     * This rule is expressed over permissions, not role names, so it works
     * unchanged for arbitrary custom roles.
     */
    private void assertCanAssignRoles(Set<UUID> roleIds) {
        if (roleIds == null || roleIds.isEmpty()) {
            return; // nothing requested
        }

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()) {
            throw new AccessDeniedException("Not authenticated");
        }

        // F8: an inactive (soft-deleted) role is treated as not found.
        List<Role> targetRoles = roleRepository.findAllById(roleIds).stream()
                .filter(role -> role.isActive())
                .toList();
        if (targetRoles.size() != roleIds.size()) {
            throw new ResourceNotFoundException("One or more role IDs not found");
        }

        for (Role role : targetRoles) {

            // (1) Data-driven gate — replaces the old ALLOWED_HR_ROLE_NAMES set.
            // Custom roles default to false, so they are denied here.
            if (!role.isHrAssignable()) {
                throw new AccessDeniedException(
                        "Role '" + role.getName()
                                + "' is not assignable through employee onboarding.");
            }

            Set<String> rolePerms = role.getPermissions().stream()
                    .map(permission -> permission.getName())
                    .collect(Collectors.toSet());

            // (2) An unconfigured role is not "safe" — treat it as privileged.
            if (rolePerms.isEmpty()) {
                throw new AccessDeniedException(
                        "Role '" + role.getName()
                                + "' has no permissions configured; refusing to assign.");
            }

            // (3) Code-level invariant, belt to RoleService's braces.
            Set<String> critical = new HashSet<>(rolePerms);
            critical.retainAll(NEVER_ONBOARDABLE_PERMISSIONS);
            if (!critical.isEmpty()) {
                throw new AccessDeniedException(
                        "Role '" + role.getName()
                                + "' carries system-level permissions " + critical
                                + " and cannot be assigned via employee onboarding.");
            }

            // (4) Can't grant what you don't have.
            PermissionGrantGuard.assertCallerHolds(rolePerms, "Cannot grant role '" + role.getName() + "'");
        }
    }

    /** Unknown status values are a client error; the enum constant lookup message names internal classes. */
    private static Employee.EmployeeStatus parseStatus(String value) {
        try {
            return Employee.EmployeeStatus.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("Invalid employee status");
        }
    }
}
