package com.almanara.edms.security.repository;

import com.almanara.edms.security.entity.RefreshToken;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, UUID> {

    Optional<RefreshToken> findByTokenHash(String tokenHash);

    /** Row lock so two concurrent refreshes with the same token are serialized. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from RefreshToken t where t.tokenHash = :hash")
    Optional<RefreshToken> findByTokenHashForUpdate(@Param("hash") String hash);

    /**
     * Share-locks the token owner's users row. Refresh must take this lock BEFORE the token row lock: session
     * revocation updates the users row first and the refresh_tokens rows second, so both paths lock in the same
     * order, and a revocation can never miss a token inserted by a concurrent refresh.
     */
    @Query(value = "select 1 from edms.users u join edms.refresh_tokens t on t.user_id = u.id "
            + "where t.token_hash = :hash for share of u", nativeQuery = true)
    Optional<Integer> lockOwnerForShare(@Param("hash") String hash);

    /** True when the user's sessions were revoked at or after the family's first token (its login) was created. */
    @Query("select case when count(u) > 0 then true else false end from User u where u.id = :userId "
            + "and u.tokensValidAfter >= (select min(t.createdAt) from RefreshToken t where t.familyId = :familyId)")
    boolean isFamilyRevokedByUser(@Param("familyId") UUID familyId, @Param("userId") UUID userId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update RefreshToken t set t.revokedAt = :now where t.familyId = :familyId and t.revokedAt is null")
    int revokeFamily(@Param("familyId") UUID familyId, @Param("now") Instant now);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update RefreshToken t set t.revokedAt = :now where t.userId = :userId and t.revokedAt is null")
    int revokeAllForUser(@Param("userId") UUID userId, @Param("now") Instant now);

    @Modifying
    @Query("delete from RefreshToken t where t.familyExpiresAt < :cutoff")
    int deleteExpired(@Param("cutoff") Instant cutoff);
}