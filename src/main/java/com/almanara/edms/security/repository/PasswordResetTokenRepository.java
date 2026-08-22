package com.almanara.edms.security.repository;

import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.security.entity.PasswordResetToken;

import java.util.Optional;
import java.util.UUID;

public interface PasswordResetTokenRepository extends BaseRepository<PasswordResetToken, UUID> {
    Optional<PasswordResetToken> findByToken(String token);
}