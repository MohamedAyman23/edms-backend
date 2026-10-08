package com.almanara.edms.security.service;

import com.almanara.edms.security.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

/**
 * Single place that kills every session of a user:
 * - tokensValidAfter = now -> every access JWT issued before now is rejected by
 * the filter
 * - all refresh tokens revoked -> no new access tokens can be minted (and a
 * later re-enable cannot resurrect them)
 */
@Service
@RequiredArgsConstructor
public class SessionRevocationService {

    private final UserRepository userRepository;
    private final RefreshTokenService refreshTokenService;

    @Transactional
    public void revokeAllSessions(UUID userId) {
        userRepository.findById(userId).ifPresent(u -> {
            u.setTokensValidAfter(Instant.now());
            userRepository.save(u);
        });
        refreshTokenService.revokeAllForUser(userId);
    }
}