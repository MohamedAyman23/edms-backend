package com.almanara.edms.document.numbering;

import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.document.numbering.entity.NumberingConfiguration;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import org.hibernate.jpa.HibernateHints;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface NumberingConfigurationRepository extends BaseRepository<NumberingConfiguration, UUID> {

    Optional<NumberingConfiguration> findByDocumentTypeCode(String documentTypeCode);

    Optional<NumberingConfiguration> findByDocumentTypeId(UUID documentTypeId);

    boolean existsByDocumentTypeId(UUID documentTypeId);

    List<NumberingConfiguration> findByDocumentTypeIdIn(Collection<UUID> documentTypeIds);

    /**
     * Lookups that take the configuration row lock until the transaction ends, so a scheme change reads the counter
     * after any in-flight allocation commits (the issued-series guard must not pass on a stale counter).
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT nc FROM NumberingConfiguration nc WHERE nc.id = :id")
    Optional<NumberingConfiguration> findByIdForUpdate(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT nc FROM NumberingConfiguration nc WHERE nc.documentType.id = :documentTypeId")
    Optional<NumberingConfiguration> findByDocumentTypeIdForUpdate(@Param("documentTypeId") UUID documentTypeId);

    /**
     * True once any number has been issued from this configuration. A NEVER counter only grows, and every YEARLY or
     * MONTHLY allocation stamps current_period; current_sequence alone misses a period restart at sequence_start 0
     * (the column has no CHECK).
     */
    @Query(value = "SELECT EXISTS (SELECT 1 FROM numbering_configurations WHERE id = :id "
            + "AND (current_sequence > 0 OR current_period IS NOT NULL))", nativeQuery = true)
    boolean hasIssuedNumbers(@Param("id") UUID id);

    /**
     * Forgets the counter period so the next number starts a fresh period.
     * current_period is only read and written by native SQL (see
     * NumberingService.NEXT_SEQUENCE_SQL), so it is not mapped on the entity.
     */
    @Modifying
    @Query(value = "UPDATE numbering_configurations SET current_period = NULL WHERE id = :id", nativeQuery = true)
    int clearCurrentPeriod(@Param("id") UUID id);

    /** Columns of {@link NumberingService#schemeOf(Object[])}, in that order. */
    String SCHEME_COLUMNS = "SELECT id, document_type_id, prefix, suffix, padding, reset_policy, number_format, "
            + "sequence_start, is_active FROM numbering_configurations";

    /**
     * Spec 015 FR-N10b: serializes scheme writes so the cross-row overlap check cannot pass twice concurrently. Taken
     * first in every scheme-writing transaction; allocation and manual numbers never take it. The query space hint
     * keeps Hibernate from flushing unrelated dirty entities (a document type being edited) before the lock, so no
     * {@code document_types} row is written ahead of the configuration row lock. MANDATORY: outside a transaction the
     * lock would be released at once.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @QueryHints(@QueryHint(name = HibernateHints.HINT_NATIVE_SPACES, value = "numbering_configurations"))
    @Query(value = "SELECT 1 FROM (SELECT pg_advisory_xact_lock(:key)) t", nativeQuery = true)
    int lockNumberingScheme(@Param("key") long key);

    /** Every configuration's scheme, purged ones excluded by definition (unlocked; deactivated ones included). */
    @QueryHints(@QueryHint(name = HibernateHints.HINT_NATIVE_SPACES, value = "numbering_configurations"))
    @Query(value = SCHEME_COLUMNS, nativeQuery = true)
    List<Object[]> findAllSchemes();

    /**
     * Locks the given configurations in id order (FR-N11c) and returns their schemes as stored now, so a manual number
     * is checked against what an allocation would format under the same locks.
     */
    @QueryHints(@QueryHint(name = HibernateHints.HINT_NATIVE_SPACES, value = "numbering_configurations"))
    @Query(value = SCHEME_COLUMNS + " WHERE id IN (:ids) ORDER BY id FOR UPDATE", nativeQuery = true)
    List<Object[]> lockSchemesInIdOrder(@Param("ids") Collection<UUID> ids);

    /**
     * True when a document, active or soft-deleted, already holds this number (the unique {@code document_number}).
     * Used by allocation to skip numbers registered manually or by another series (spec 015 FR-N17).
     */
    @QueryHints(@QueryHint(name = HibernateHints.HINT_NATIVE_SPACES, value = "generated_documents"))
    @Query(value = "SELECT EXISTS (SELECT 1 FROM generated_documents WHERE document_number = :number)",
            nativeQuery = true)
    boolean isDocumentNumberRegistered(@Param("number") String number);
}