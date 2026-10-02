package com.almanara.edms.security.jwt;

import com.almanara.edms.security.principal.AppUserPrincipal;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtParser;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

/**
 * Issues and verifies ACCESS tokens only.
 * Refresh tokens are opaque, hashed and stored in the DB (see RefreshTokenService),
 * so there is deliberately no JWT refresh-token code path here (fixes AUTH-02 structurally).
 */
@Service
public class JwtService {

    public static final String PURPOSE_ACCESS = "access";
    private static final String CLAIM_PURPOSE = "typ";

    private final String issuer;
    /** Bounds how long an already-issued access token can outlive a change not covered by tokensValidAfter/blacklist. */
    private final long accessTokenTtlMinutes;
    private final SecretKey signingKey;
    private final JwtParser parser;

    public JwtService(
            @Value("${app.jwt.secret}") String secret,
            @Value("${app.jwt.issuer:almanara-edms}") String issuer,
            @Value("${app.jwt.access-token-ttl-minutes:15}") long accessTokenTtlMinutes,
            @Value("${app.jwt.clock-skew-seconds:30}") long clockSkewSeconds) {

        byte[] keyBytes = secret.getBytes(StandardCharsets.UTF_8);
        if (keyBytes.length < 32) {
            throw new IllegalStateException("app.jwt.secret must be at least 32 bytes (256 bits)");
        }
        this.issuer = issuer;
        this.accessTokenTtlMinutes = accessTokenTtlMinutes;
        this.signingKey = Keys.hmacShaKeyFor(keyBytes);
        // Signature, expiry, issuer AND purpose are all enforced inside the parser: a token that is not
        // a valid, unexpired ACCESS token issued by us cannot even be parsed.
        this.parser = Jwts.parser()
                .verifyWith(signingKey)
                .requireIssuer(issuer)
                .require(CLAIM_PURPOSE, PURPOSE_ACCESS)
                .clockSkewSeconds(clockSkewSeconds)
                .build();
    }

    /** Subject is the immutable user id (not the username), so renames cannot orphan or hijack tokens. */
    public String generateAccessToken(AppUserPrincipal principal) {
        Instant now = Instant.now();
        return Jwts.builder()
                .id(UUID.randomUUID().toString())
                .issuer(issuer)
                .subject(principal.getId().toString())
                .claim(CLAIM_PURPOSE, PURPOSE_ACCESS)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(accessTokenTtlMinutes * 60)))
                .signWith(signingKey)
                .compact();
    }

    /** Parses ONCE and returns verified claims. Throws JwtException for anything invalid, expired or non-access. */
    public Claims parseAccessToken(String token) {
        return parser.parseSignedClaims(token).getPayload();
    }
}