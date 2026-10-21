package com.almanara.edms.security.principal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;

import com.almanara.edms.security.entity.Permission;
import com.almanara.edms.security.entity.Role;
import com.almanara.edms.security.entity.User;

/** Soft-deleted users, roles and permissions must not grant anything. */
class AppUserPrincipalTest {

    @Test
    void fullyActiveDataKeepsEveryRoleAndPermission() {
        User user = user(role("SALES", permission("ORDER_READ"), permission("ORDER_CREATE")),
                role("AUDITOR", permission("AUDIT_READ")));

        AppUserPrincipal principal = AppUserPrincipal.from(user);

        assertThat(principal.isEnabled()).isTrue();
        assertThat(principal.getRoles()).containsExactlyInAnyOrder("SALES", "AUDITOR");
        assertThat(principal.getPermissions()).containsExactlyInAnyOrder("ORDER_READ", "ORDER_CREATE", "AUDIT_READ");
        assertThat(authorities(principal)).containsExactlyInAnyOrder("ORDER_READ", "ORDER_CREATE", "AUDIT_READ");
    }

    @Test
    void inactiveRoleGrantsNeitherItsRoleNorItsPermissions() {
        Role deleted = role("OLD", permission("SECRET_READ"));
        deleted.setActive(false);
        User user = user(role("SALES", permission("ORDER_READ")), deleted);

        AppUserPrincipal principal = AppUserPrincipal.from(user);

        assertThat(principal.getRoles()).containsExactly("SALES");
        assertThat(authorities(principal)).containsExactlyInAnyOrder("ORDER_READ");
    }

    @Test
    void inactivePermissionIsNotGrantedEvenThroughAnActiveRole() {
        Permission deleted = permission("ORDER_DELETE");
        deleted.setActive(false);
        User user = user(role("SALES", permission("ORDER_READ"), deleted));

        AppUserPrincipal principal = AppUserPrincipal.from(user);

        assertThat(principal.getPermissions()).containsExactly("ORDER_READ");
        assertThat(authorities(principal)).containsExactlyInAnyOrder("ORDER_READ");
    }

    @Test
    void aRoleNameIsNeverAnAuthoritySoNamingARoleAfterAPermissionGrantsNothing() {
        // RoleController checks hasAuthority('ROLE_UPDATE'): a role named UPDATE must not hand its members that
        // permission without a grant check (Spec 011 DL-20)
        User user = user(role("UPDATE", permission("ORDER_READ")), role("PURGE"));

        AppUserPrincipal principal = AppUserPrincipal.from(user);

        assertThat(principal.getRoles()).containsExactlyInAnyOrder("UPDATE", "PURGE");
        assertThat(authorities(principal)).containsExactly("ORDER_READ");
    }

    @Test
    void softDeletedUserIsDisabledEvenWhenEnabledIsTrue() {
        User user = user(role("SALES", permission("ORDER_READ")));
        user.setEnabled(true);
        user.setActive(false);

        assertThat(AppUserPrincipal.from(user).isEnabled()).isFalse();
    }

    private static User user(Role... roles) {
        User user = new User();
        user.setId(UUID.randomUUID());
        user.setUsername("jane");
        user.setRoles(Set.of(roles));
        return user;
    }

    private static Role role(String name, Permission... permissions) {
        Role role = new Role();
        role.setName(name);
        role.setPermissions(Set.of(permissions));
        return role;
    }

    private static Permission permission(String name) {
        Permission permission = new Permission();
        permission.setName(name);
        return permission;
    }

    private static Set<String> authorities(AppUserPrincipal principal) {
        return principal.getAuthorities().stream().map(GrantedAuthority::getAuthority)
                .collect(Collectors.toSet());
    }
}
