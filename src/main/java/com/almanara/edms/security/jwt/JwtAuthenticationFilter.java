package com.almanara.edms.security.jwt;

import com.almanara.edms.security.principal.AppUserPrincipal;
import com.almanara.edms.security.service.CustomUserDetailsService;
import com.almanara.edms.security.service.TokenBlacklistService;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

@Slf4j
@Component
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    /** Set when the token blacklist (Redis) could not be checked; the entry point then answers 503. */
    public static final String AUTH_UNAVAILABLE_ATTRIBUTE = JwtAuthenticationFilter.class.getName() + ".AUTH_UNAVAILABLE";

    private final JwtService jwtService;
    private final CustomUserDetailsService userDetailsService;
    private final TokenBlacklistService blacklistService;

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {

        String authHeader = request.getHeader("Authorization");
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            filterChain.doFilter(request, response);
            return;
        }

        String jwt = authHeader.substring(7);

        try {
            // (1) signature + expiry + issuer + purpose=access, all in one parse
            Claims claims = jwtService.parseAccessToken(jwt);

            if (SecurityContextHolder.getContext().getAuthentication() == null) {
                // (2) cheap Redis check first, before touching the database
                boolean blacklistUnavailable = false;
                boolean blacklisted = false;
                try {
                    blacklisted = blacklistService.isBlacklisted(claims.getId());
                } catch (DataAccessException e) {
                    // Fail closed: a token that cannot be checked is never authenticated. The request continues
                    // anonymously, so public auth endpoints (logout, refresh) still run, and protected endpoints
                    // get 503 from AuthenticationUnavailableEntryPoint instead of a misleading 403.
                    log.warn("Token blacklist unavailable on {}: {}", request.getRequestURI(), e.getMessage());
                    request.setAttribute(AUTH_UNAVAILABLE_ATTRIBUTE, Boolean.TRUE);
                    blacklistUnavailable = true;
                }

                if (blacklisted) {
                    log.debug("Blacklisted token on {}", request.getRequestURI());
                } else if (!blacklistUnavailable) {
                    String subject = claims.getSubject();
                    if (subject == null) {
                        throw new IllegalArgumentException("Token has no subject");
                    }
                    // The subject is the user ID, so load by ID (NOT loadUserByUsername).
                    AppUserPrincipal user = userDetailsService.loadUserById(UUID.fromString(subject));

                    // (3) live account state: disabled / locked / soft-deleted users are rejected immediately
                    // (4) token issued before the user's "revoke all sessions" marker is rejected
                    if (user.isEnabled()
                            && user.isAccountNonLocked()
                            && !issuedBeforeRevocation(claims, user)) {

                        UsernamePasswordAuthenticationToken authToken =
                                new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities());
                        authToken.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
                        SecurityContextHolder.getContext().setAuthentication(authToken);
                    } else {
                        log.debug("Rejected token for inactive/revoked user on {}", request.getRequestURI());
                    }
                }
            }
        } catch (JwtException | IllegalArgumentException | UsernameNotFoundException e) {
            log.debug("Rejected JWT on {}: {}", request.getRequestURI(), e.getMessage());
        }

        filterChain.doFilter(request, response);
    }

    /** iat has 1-second resolution, so compare conservatively at second precision. */
    private boolean issuedBeforeRevocation(Claims claims, AppUserPrincipal user) {
        Instant cutoff = user.getTokensValidAfter();
        if (cutoff == null) {
            return false;
        }
        Instant iat = claims.getIssuedAt().toInstant();
        return !iat.isAfter(cutoff.truncatedTo(ChronoUnit.SECONDS));
    }
}