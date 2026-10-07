package com.almanara.edms.security.service;

import java.util.UUID;

import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.almanara.edms.security.dto.AuthResponse;
import com.almanara.edms.security.dto.ClientInfo;
import com.almanara.edms.security.dto.LoginRequest;
import com.almanara.edms.security.dto.RegisterRequest;
import com.almanara.edms.security.entity.Role;
import com.almanara.edms.security.entity.User;
import com.almanara.edms.security.jwt.JwtService;
import com.almanara.edms.security.principal.AppUserPrincipal;
import com.almanara.edms.security.repository.RoleRepository;
import com.almanara.edms.security.repository.UserRepository;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {

    private final AuthenticationManager authenticationManager;
    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final TokenBlacklistService blacklistService;
    private final RefreshTokenService refreshTokenService;
    private final CustomUserDetailsService userDetailsService;
    private final SessionRevocationService sessionRevocationService;

    /**
     * Login. DaoAuthenticationProvider already rejects disabled/locked accounts and bad passwords,
     * and returns our AppUserPrincipal, so no second DB query is needed.
     */
    public AuthResponse authenticate(LoginRequest request, ClientInfo client) {
        Authentication auth = authenticationManager.authenticate(
                new UsernamePasswordAuthenticationToken(request.username(), request.password()));
        AppUserPrincipal principal = (AppUserPrincipal) auth.getPrincipal();

        String accessToken = jwtService.generateAccessToken(principal);
        String refreshToken = refreshTokenService.issueNewFamily(principal.getId(), client);
        return toResponse(principal, accessToken, refreshToken);
    }

    /** Bootstrap admin only. */
    @Transactional
    public AuthResponse register(RegisterRequest request) {
        // Fast path: once the system is set up, never take a lock.
        if (userRepository.count() > 0) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Registration is disabled after initial setup");
        }

        // Serialise concurrent bootstrap calls on the ADMINISTRATOR role row. The loser waits here until the
        // winner commits, and the re-check below (a fresh READ COMMITTED snapshot) then sees the first admin.
        Role admin = roleRepository.findByNameForUpdate("ADMINISTRATOR")
                .orElseThrow(() -> new IllegalStateException("ADMINISTRATOR role is not seeded"));
        if (userRepository.count() > 0) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Registration is disabled after initial setup");
        }

        if (userRepository.existsByUsername(request.username())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Username already exists");
        }
        if (userRepository.existsByEmail(request.email())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Email already exists");
        }

        User user = new User();
        user.setUsername(request.username());
        user.setEmail(request.email());
        user.setFullName(request.fullName());
        user.setPasswordHash(passwordEncoder.encode(request.password()));
        user.setRoles(java.util.Set.of(admin));

        User saved = userRepository.save(user);

        return AuthResponse.builder()
                .id(saved.getId())
                .username(saved.getUsername())
                .email(saved.getEmail())
                .fullName(saved.getFullName())
                .build();
    }

    /**
     * Rotates the refresh token and issues a new access token.
     * A JWT (access token) can never be used here: the input is looked up by hash in the DB.
     * noRollbackFor keeps the "revoke on reuse / disabled user" writes from being rolled back by the 401.
     */
    @Transactional(noRollbackFor = ResponseStatusException.class)
    public AuthResponse refresh(String refreshToken, ClientInfo client) {
        RefreshTokenService.Rotated rotated = refreshTokenService.rotate(refreshToken, client);

        AppUserPrincipal principal;
        try {
            principal = userDetailsService.loadUserById(rotated.userId());
        } catch (org.springframework.security.core.userdetails.UsernameNotFoundException e) {
            refreshTokenService.revokeAllForUser(rotated.userId());
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid refresh token");
        }

        if (!principal.isEnabled() || !principal.isAccountNonLocked()) {
            refreshTokenService.revokeAllForUser(principal.getId());
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid refresh token");
        }

        return toResponse(principal, jwtService.generateAccessToken(principal), rotated.rawToken());
    }

    /**
     * Logout this session: blacklist the access token's jti and revoke the refresh-token family.
     * Client should send both; either one alone still does its part.
     */
    public void logout(String authHeader, String refreshToken) {
        DataAccessException blacklistFailure = null;
        if (authHeader != null && authHeader.startsWith("Bearer ")) {
            try {
                Claims claims = jwtService.parseAccessToken(authHeader.substring(7));
                long ttl = (claims.getExpiration().getTime() - System.currentTimeMillis()) / 1000;
                blacklistService.blacklistJti(claims.getId(), ttl);
            } catch (JwtException | IllegalArgumentException e) {
                log.debug("Logout with invalid/expired access token: {}", e.getMessage());
            } catch (DataAccessException e) {
                // Redis is unavailable: still end the refresh session below, then report the failure.
                blacklistFailure = e;
            }
        }
        refreshTokenService.revokeFamilyOf(refreshToken);
        if (blacklistFailure != null) {
            log.warn("Logout could not blacklist the access token: {}", blacklistFailure.getMessage());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Logout could not be completed, please try again", blacklistFailure);
        }
    }

    /** "Log out of all devices". */
    public void logoutAll(UUID userId) {
        sessionRevocationService.revokeAllSessions(userId);
    }

    private AuthResponse toResponse(AppUserPrincipal p, String accessToken, String refreshToken) {
        return AuthResponse.builder()
                .id(p.getId())
                .username(p.getUsername())
                .email(p.getEmail())
                .fullName(p.getFullName())
                .roles(p.getRoles())
                .permissions(p.getPermissions())
                .accessToken(accessToken)
                .refreshToken(refreshToken)
                .build();
    }
}