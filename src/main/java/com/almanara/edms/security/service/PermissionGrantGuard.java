package com.almanara.edms.security.service;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import com.almanara.edms.security.principal.AppUserPrincipal;

/**
 * "Can't grant what you don't have": shared checks for every path that grants permissions, directly (role
 * permissions) or through roles (user/employee role assignment). Reads the current caller from the
 * security context, whose authorities are loaded live from the database on every request.
 */
public final class PermissionGrantGuard {

    private PermissionGrantGuard() {
    }

    /** The authenticated caller's user id. Fails closed when the caller cannot be identified. */
    public static UUID currentUserId() {
        if (authenticated().getPrincipal() instanceof AppUserPrincipal principal) {
            return principal.getId();
        }
        throw new AccessDeniedException("Cannot identify the current user");
    }

    /** Throws {@link AccessDeniedException} unless the caller holds every permission in {@code permissionNames}. */
    public static void assertCallerHolds(Set<String> permissionNames, String context) {
        if (permissionNames == null || permissionNames.isEmpty()) {
            return; // nothing granted
        }
        Set<String> callerAuthorities = authenticated().getAuthorities().stream()
                .map(grantedAuthority -> grantedAuthority.getAuthority())
                .collect(Collectors.toSet());
        if (!callerAuthorities.containsAll(permissionNames)) {
            Set<String> missing = new HashSet<>(permissionNames);
            missing.removeAll(callerAuthorities);
            throw new AccessDeniedException(context + " — you do not possess: " + missing);
        }
    }

    private static Authentication authenticated() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()) {
            throw new AccessDeniedException("Not authenticated");
        }
        return auth;
    }
}
