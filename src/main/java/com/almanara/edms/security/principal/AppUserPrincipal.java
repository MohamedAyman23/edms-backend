package com.almanara.edms.security.principal;

import com.almanara.edms.security.entity.User;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Immutable snapshot of a user for the duration of one request / login.
 * Carries everything AuthService needs so no second DB query is required.
 */
public class AppUserPrincipal implements UserDetails {

    private final UUID id;
    private final String username;
    private final String email;
    private final String fullName;
    private final String passwordHash;
    private final boolean enabled;
    private final boolean accountNonLocked;
    private final Instant tokensValidAfter;
    private final Set<String> roles;
    private final Set<String> permissions;
    private final Set<GrantedAuthority> authorities;

    private AppUserPrincipal(UUID id, String username, String email, String fullName, String passwordHash,
            boolean enabled, boolean accountNonLocked, Instant tokensValidAfter,
            Set<String> roles, Set<String> permissions) {
        this.id = id;
        this.username = username;
        this.email = email;
        this.fullName = fullName;
        this.passwordHash = passwordHash;
        this.enabled = enabled;
        this.accountNonLocked = accountNonLocked;
        this.tokensValidAfter = tokensValidAfter;
        this.roles = Set.copyOf(roles);
        this.permissions = Set.copyOf(permissions);

        // Only permission names are authorities. A "ROLE_" + role-name authority would let a role named UPDATE grant
        // the ROLE_UPDATE permission without any grant check, and nothing checks role authorities (Spec 011 DL-20).
        Set<GrantedAuthority> auth = new HashSet<>();
        permissions.forEach(p -> auth.add(new SimpleGrantedAuthority(p)));
        this.authorities = Set.copyOf(auth);
    }

    /**
     * Requires roles + permissions to be fetched (JOIN FETCH) by the caller.
     * Soft-deleted (inactive) roles and permissions grant nothing, and a soft-deleted user is disabled.
     */
    public static AppUserPrincipal from(User user) {
        Set<String> roles = new HashSet<>();
        Set<String> permissions = new HashSet<>();
        user.getRoles().stream().filter(role -> role.isActive()).forEach(role -> {
            roles.add(role.getName());
            role.getPermissions().stream().filter(p -> p.isActive()).forEach(p -> permissions.add(p.getName()));
        });
        return new AppUserPrincipal(user.getId(), user.getUsername(), user.getEmail(), user.getFullName(),
                user.getPasswordHash(), user.isEnabled() && user.isActive(), user.isAccountNonLocked(),
                user.getTokensValidAfter(), roles, permissions);
    }

    public UUID getId() {
        return id;
    }

    public String getEmail() {
        return email;
    }

    public String getFullName() {
        return fullName;
    }

    public Instant getTokensValidAfter() {
        return tokensValidAfter;
    }

    public Set<String> getRoles() {
        return roles;
    }

    public Set<String> getPermissions() {
        return permissions;
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return authorities;
    }

    @Override
    public String getPassword() {
        return passwordHash;
    }

    @Override
    public String getUsername() {
        return username;
    }

    @Override
    public boolean isAccountNonExpired() {
        return true;
    }

    @Override
    public boolean isAccountNonLocked() {
        return accountNonLocked;
    }

    @Override
    public boolean isCredentialsNonExpired() {
        return true;
    }

    @Override
    public boolean isEnabled() {
        return enabled;
    }
}