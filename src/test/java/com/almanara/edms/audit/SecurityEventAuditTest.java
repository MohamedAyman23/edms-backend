package com.almanara.edms.audit;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.service.SequenceNumberService;
import com.almanara.edms.email.message.service.SystemEmailService;
import com.almanara.edms.hr.department.repository.DepartmentRepository;
import com.almanara.edms.hr.employee.entity.Employee;
import com.almanara.edms.hr.employee.mapper.EmployeeMapperImpl;
import com.almanara.edms.hr.employee.repository.EmployeeRepository;
import com.almanara.edms.hr.employee.service.EmployeeService;
import com.almanara.edms.hr.position.repository.PositionRepository;
import com.almanara.edms.security.dto.ClientInfo;
import com.almanara.edms.security.dto.LoginRequest;
import com.almanara.edms.security.dto.RolePermissionPatchRequest;
import com.almanara.edms.security.entity.PasswordResetToken;
import com.almanara.edms.security.entity.Permission;
import com.almanara.edms.security.entity.RefreshToken;
import com.almanara.edms.security.entity.Role;
import com.almanara.edms.security.entity.User;
import com.almanara.edms.security.jwt.JwtService;
import com.almanara.edms.security.mapper.RoleMapperImpl;
import com.almanara.edms.security.principal.AppUserPrincipal;
import com.almanara.edms.security.repository.PasswordResetTokenRepository;
import com.almanara.edms.security.repository.PermissionRepository;
import com.almanara.edms.security.repository.RefreshTokenRepository;
import com.almanara.edms.security.repository.RoleRepository;
import com.almanara.edms.security.repository.UserRepository;
import com.almanara.edms.security.service.AuthService;
import com.almanara.edms.security.service.CustomUserDetailsService;
import com.almanara.edms.security.service.PasswordResetService;
import com.almanara.edms.security.service.RefreshTokenService;
import com.almanara.edms.security.service.RoleService;
import com.almanara.edms.security.service.SessionRevocationService;
import com.almanara.edms.security.service.TokenBlacklistService;

/** F4: every security-relevant event writes an audit row with a fixed action name. */
class SecurityEventAuditTest {

    private final AuditLogService audit = mock(AuditLogService.class);
    private final AuthenticationManager authenticationManager = mock(AuthenticationManager.class);
    private final RefreshTokenService refreshTokenService = mock(RefreshTokenService.class);
    private final AuthService authService = new AuthService(authenticationManager, mock(UserRepository.class),
            mock(RoleRepository.class), mock(PasswordEncoder.class), mock(JwtService.class),
            mock(TokenBlacklistService.class), refreshTokenService, mock(CustomUserDetailsService.class),
            mock(SessionRevocationService.class), audit, false);

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    // ==================== AuthService ====================

    @Test
    void loginSuccessIsAuditedWithTheUserWhoLoggedIn() {
        User user = user();
        AppUserPrincipal principal = AppUserPrincipal.from(user);
        when(authenticationManager.authenticate(any()))
                .thenReturn(new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));

        authService.authenticate(new LoginRequest("jane", "pw"), new ClientInfo("agent", "10.0.0.7"));

        verify(audit).logSecurityEvent("User", user.getId().toString(), "LOGIN_SUCCESS", user.getId(), "jane",
                null);
    }

    @Test
    void loginFailureIsAuditedInItsOwnTransactionWithoutAnActorAndTheErrorIsUnchanged() {
        BadCredentialsException failure = new BadCredentialsException("Bad credentials");
        when(authenticationManager.authenticate(any())).thenThrow(failure);

        assertThatThrownBy(() -> authService.authenticate(new LoginRequest("jane", "wrong"),
                new ClientInfo("agent", "10.0.0.7"))).isSameAs(failure);

        verify(audit).logSecurityEventInNewTransaction("Authentication", "jane", "LOGIN_FAILURE", null, null,
                "BadCredentialsException");
    }

    @Test
    void loginFailureTruncatesTheAttemptedUsernameToTheEntityIdColumn() {
        when(authenticationManager.authenticate(any())).thenThrow(new BadCredentialsException("Bad credentials"));
        String longName = "x".repeat(80);

        assertThatThrownBy(() -> authService.authenticate(new LoginRequest(longName, "wrong"),
                new ClientInfo("agent", "10.0.0.7"))).isInstanceOf(BadCredentialsException.class);

        verify(audit).logSecurityEventInNewTransaction("Authentication", "x".repeat(50), "LOGIN_FAILURE", null,
                null, "BadCredentialsException");
    }

    @Test
    void logoutIsAuditedAgainstTheSessionOwner() {
        UUID owner = UUID.randomUUID();
        when(refreshTokenService.revokeFamilyOf("refresh-raw")).thenReturn(Optional.of(owner));

        authService.logout(null, "refresh-raw");

        verify(audit).logAction("User", owner.toString(), "LOGOUT", null, null);
    }

    @Test
    void logoutWithNothingToRevokeIsNotAudited() {
        when(refreshTokenService.revokeFamilyOf(any())).thenReturn(Optional.empty());

        authService.logout(null, "unknown");

        verifyNoInteractions(audit);
    }

    @Test
    void logoutAllIsAudited() {
        UUID userId = UUID.randomUUID();

        authService.logoutAll(userId);

        verify(audit).logAction("User", userId.toString(), "LOGOUT_ALL", null, null);
    }

    // ==================== RefreshTokenService ====================

    @Test
    void refreshTokenReuseIsAuditedInATransactionThatSurvivesThe401() {
        RefreshTokenRepository repository = mock(RefreshTokenRepository.class);
        RefreshTokenService service = new RefreshTokenService(repository, audit);
        ReflectionTestUtils.setField(service, "reuseGraceSeconds", 10L);
        RefreshToken token = new RefreshToken();
        token.setUserId(UUID.randomUUID());
        token.setFamilyId(UUID.randomUUID());
        token.setRotatedAt(Instant.now().minusSeconds(60));
        when(repository.lockOwnerForShare(anyString())).thenReturn(Optional.of(1));
        when(repository.findByTokenHashForUpdate(anyString())).thenReturn(Optional.of(token));

        assertThatThrownBy(() -> service.rotate("reused", new ClientInfo("agent", "10.0.0.7")))
                .isInstanceOf(ResponseStatusException.class);

        verify(repository).revokeFamily(eq(token.getFamilyId()), any());
        verify(audit).logSecurityEventInNewTransaction("User", token.getUserId().toString(), "REFRESH_TOKEN_REUSE",
                null, null, Map.of("familyId", token.getFamilyId().toString()));
    }

    // ==================== PasswordResetService ====================

    @Test
    void passwordResetRequestIsAuditedOnlyForAnEnabledAccount() {
        UserRepository users = mock(UserRepository.class);
        PasswordResetService service = new PasswordResetService(users, mock(PasswordResetTokenRepository.class),
                mock(PasswordEncoder.class), mock(SystemEmailService.class), mock(SessionRevocationService.class),
                audit);
        User user = user();
        when(users.findByEmail("jane@example.test")).thenReturn(Optional.of(user));

        service.createResetToken("unknown@example.test");
        verifyNoInteractions(audit);

        service.createResetToken("jane@example.test");
        verify(audit).logAction("User", user.getId().toString(), "PASSWORD_RESET_REQUESTED", null, null);
    }

    @Test
    void passwordResetCompletionIsAudited() {
        PasswordResetTokenRepository tokens = mock(PasswordResetTokenRepository.class);
        PasswordResetService service = new PasswordResetService(mock(UserRepository.class), tokens,
                mock(PasswordEncoder.class), mock(SystemEmailService.class), mock(SessionRevocationService.class),
                audit);
        User user = user();
        PasswordResetToken token = new PasswordResetToken();
        token.setUser(user);
        token.setUsed(false);
        token.setExpiresAt(Instant.now().plusSeconds(600));
        when(tokens.findByTokenHashForUpdate(anyString())).thenReturn(Optional.of(token));

        service.resetPassword("raw-token", "a-new-password");

        verify(audit).logAction("User", user.getId().toString(), "PASSWORD_RESET", null, null);
    }

    // ==================== RoleService ====================

    @Test
    void rolePermissionPatchAddAndRemoveAreAuditedWithPermissionNamesBeforeAndAfter() {
        RoleRepository roles = mock(RoleRepository.class);
        PermissionRepository permissions = mock(PermissionRepository.class);
        RoleService service = new RoleService(roles, new RoleMapperImpl(), permissions, audit);
        Permission read = permission("SHIPMENT_READ");
        Permission write = permission("SHIPMENT_WRITE");
        Role role = new Role();
        role.setId(UUID.randomUUID());
        role.setActive(true);
        role.setName("CLERK");
        role.setPermissions(new HashSet<>(Set.of(read)));
        when(roles.findById(role.getId())).thenReturn(Optional.of(role));
        when(roles.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(permissions.findAllById(any())).thenReturn(List.of(write));
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("admin", null,
                List.of(new SimpleGrantedAuthority("ROLE_UPDATE"), new SimpleGrantedAuthority("SHIPMENT_WRITE"))));
        String id = role.getId().toString();

        service.addPermissions(role.getId(), Set.of(write.getId()));
        verify(audit).logAction("Role", id, "PERMISSIONS_CHANGE", List.of("SHIPMENT_READ"),
                List.of("SHIPMENT_READ", "SHIPMENT_WRITE"));

        service.removePermissions(role.getId(), Set.of(write.getId()));
        verify(audit).logAction("Role", id, "PERMISSIONS_CHANGE", List.of("SHIPMENT_READ", "SHIPMENT_WRITE"),
                List.of("SHIPMENT_READ"));

        service.patchPermissions(role.getId(), new RolePermissionPatchRequest(Set.of(write.getId()),
                Set.of(read.getId())));
        verify(audit).logAction("Role", id, "PERMISSIONS_CHANGE", List.of("SHIPMENT_READ"),
                List.of("SHIPMENT_WRITE"));
    }

    // ==================== EmployeeService ====================

    @Test
    void employeeTerminationIsAudited() {
        EmployeeRepository employees = mock(EmployeeRepository.class);
        EmployeeService service = new EmployeeService(employees, new EmployeeMapperImpl(),
                mock(DepartmentRepository.class), mock(PositionRepository.class), mock(UserRepository.class),
                mock(RoleRepository.class), mock(PasswordEncoder.class), mock(SequenceNumberService.class),
                mock(SessionRevocationService.class), audit);
        Employee employee = new Employee();
        employee.setId(UUID.randomUUID());
        employee.setStatus(Employee.EmployeeStatus.ACTIVE);
        when(employees.findById(employee.getId())).thenReturn(Optional.of(employee));
        when(employees.save(any())).thenAnswer(inv -> inv.getArgument(0));

        service.terminate(employee.getId(), LocalDate.of(2026, 10, 7), "left");

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("terminationDate", LocalDate.of(2026, 10, 7));
        details.put("terminationReason", "left");
        verify(audit).logAction("Employee", employee.getId().toString(), "TERMINATE", "ACTIVE", details);
    }

    // ==================== helpers ====================

    private static User user() {
        User user = new User();
        user.setId(UUID.randomUUID());
        user.setUsername("jane");
        user.setEmail("jane@example.test");
        user.setFullName("Jane");
        user.setActive(true);
        user.setEnabled(true);
        user.setRoles(new HashSet<>());
        return user;
    }

    private static Permission permission(String name) {
        Permission permission = new Permission();
        permission.setId(UUID.randomUUID());
        permission.setActive(true);
        permission.setName(name);
        return permission;
    }
}
