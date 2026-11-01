package com.almanara.edms.hr.employee.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.service.SequenceNumberService;
import com.almanara.edms.hr.department.repository.DepartmentRepository;
import com.almanara.edms.hr.employee.dto.EmployeeRequest;
import com.almanara.edms.hr.employee.entity.Employee;
import com.almanara.edms.hr.employee.mapper.EmployeeMapper;
import com.almanara.edms.hr.employee.repository.EmployeeRepository;
import com.almanara.edms.hr.position.repository.PositionRepository;
import com.almanara.edms.security.entity.Permission;
import com.almanara.edms.security.entity.Role;
import com.almanara.edms.security.entity.User;
import com.almanara.edms.security.repository.RoleRepository;
import com.almanara.edms.security.repository.UserRepository;
import com.almanara.edms.security.service.SessionRevocationService;

/** Onboarding rule 4: HR can only grant an hr_assignable role whose permissions HR itself holds. */
class EmployeeServiceRoleGrantTest {

    private final EmployeeRepository repository = mock(EmployeeRepository.class);
    private final EmployeeMapper mapper = mock(EmployeeMapper.class);
    private final UserRepository userRepository = mock(UserRepository.class);
    private final RoleRepository roleRepository = mock(RoleRepository.class);
    private final PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
    private EmployeeService service;
    private Role clerk;

    @BeforeEach
    void setUp() {
        service = spy(new EmployeeService(repository, mapper, mock(DepartmentRepository.class),
                mock(PositionRepository.class), userRepository, roleRepository, passwordEncoder,
                mock(SequenceNumberService.class), mock(SessionRevocationService.class),
                mock(AuditLogService.class)));
        doReturn(null).when(service).enrichOne(any());
        when(mapper.toEntity(any())).thenReturn(new Employee());
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(userRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(passwordEncoder.encode(any())).thenReturn("{encoded}");

        clerk = new Role();
        clerk.setId(UUID.randomUUID());
        clerk.setActive(true);
        clerk.setName("CLERK");
        clerk.setHrAssignable(true);
        clerk.setPermissions(Arrays.stream(new String[] { "SHIPMENT_READ", "INVOICE_READ" }).map(name -> {
            Permission permission = new Permission();
            permission.setId(UUID.randomUUID());
            permission.setName(name);
            return permission;
        }).collect(Collectors.toSet()));
        when(roleRepository.findAllById(any())).thenReturn(List.of(clerk));
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void hrCannotGrantARoleCarryingAPermissionTheyDoNotHold() {
        authenticateWith("EMPLOYEE_CREATE", "SHIPMENT_READ");

        assertThatThrownBy(() -> service.create(request()))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessage("Cannot grant role 'CLERK' — you do not possess: [INVOICE_READ]");
        verify(userRepository, never()).save(any());
    }

    @Test
    void hrCanGrantARoleWhosePermissionsTheyHold() {
        authenticateWith("EMPLOYEE_CREATE", "SHIPMENT_READ", "INVOICE_READ");

        service.create(request());

        verify(userRepository).save(any(User.class));
    }

    @Test
    void hrCannotGrantARoleCarryingASystemLevelPermissionEvenWhenTheyHoldIt() {
        // DOC-GAP-11: USER_UPDATE (changes a user's roles) was missing from the list before.
        Permission userUpdate = new Permission();
        userUpdate.setId(UUID.randomUUID());
        userUpdate.setName("USER_UPDATE");
        clerk.getPermissions().add(userUpdate);
        authenticateWith("EMPLOYEE_CREATE", "SHIPMENT_READ", "INVOICE_READ", "USER_UPDATE");

        assertThatThrownBy(() -> service.create(request()))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessage("Role 'CLERK' carries system-level permissions [USER_UPDATE]"
                        + " and cannot be assigned via employee onboarding.");
        verify(userRepository, never()).save(any());
    }

    /** Owner decision 2026-10-31: SHIPMENT_PURGE belongs to the ADMINISTRATOR system role only. */
    @Test
    void hrCannotGrantARoleCarryingShipmentPurgeEvenWhenTheyHoldIt() {
        Permission purge = new Permission();
        purge.setId(UUID.randomUUID());
        purge.setName("SHIPMENT_PURGE");
        clerk.getPermissions().add(purge);
        authenticateWith("EMPLOYEE_CREATE", "SHIPMENT_READ", "INVOICE_READ", "SHIPMENT_PURGE");

        assertThatThrownBy(() -> service.create(request()))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessage("Role 'CLERK' carries system-level permissions [SHIPMENT_PURGE]"
                        + " and cannot be assigned via employee onboarding.");
        verify(userRepository, never()).save(any());
    }

    @Test
    void hrCannotGrantARoleCarryingAuditReadLikeTheSeededManagementRole() {
        // DOC-GAP-12 (decisions 23): seeded MANAGEMENT is flagged hr_assignable but holds AUDIT_READ; HR onboarding
        // refuses it, and that refusal is the intended behaviour.
        Permission auditRead = new Permission();
        auditRead.setId(UUID.randomUUID());
        auditRead.setName("AUDIT_READ");
        clerk.setName("MANAGEMENT");
        clerk.getPermissions().add(auditRead);
        authenticateWith("EMPLOYEE_CREATE", "SHIPMENT_READ", "INVOICE_READ", "AUDIT_READ");

        assertThatThrownBy(() -> service.create(request()))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessage("Role 'MANAGEMENT' carries system-level permissions [AUDIT_READ]"
                        + " and cannot be assigned via employee onboarding.");
        verify(userRepository, never()).save(any());
    }

    @Test
    void inactiveRoleIsRejectedAsNotFound() {
        authenticateWith("EMPLOYEE_CREATE", "SHIPMENT_READ", "INVOICE_READ");
        clerk.setActive(false);

        assertThatThrownBy(() -> service.create(request()))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("One or more role IDs not found");
        verify(userRepository, never()).save(any());
    }

    @Test
    void unauthenticatedCallerIsRejected() {
        assertThatThrownBy(() -> service.create(request()))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessage("Not authenticated");
        verify(userRepository, never()).save(any());
    }

    private static void authenticateWith(String... authorities) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("hr", null,
                Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList()));
    }

    private EmployeeRequest request() {
        return new EmployeeRequest(
                "EMP-900", "Jane", "Doe", null, null, null, null, null, null, null,
                "jane@example.test", null, null, null,
                LocalDate.of(2026, 1, 1), null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null,
                true, "Jane", "other@example.test", Set.of(clerk.getId()));
    }
}
