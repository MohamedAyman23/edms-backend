package com.almanara.edms.company;

import com.almanara.edms.company.entity.Company;
import com.almanara.edms.common.repository.BaseRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;
import java.util.UUID;

public interface CompanyRepository extends BaseRepository<Company, UUID> {

    /**
     * Finds a company by its email address.
     *
     * @param email the email to search for
     * @return Optional containing the found company, or empty if not found
     */
    Optional<Company> findByEmail(String email);

    // Inactive (soft-deleted) rows may share an email with an active one: prefer the active row, never fail on two.
    Optional<Company> findFirstByEmailOrderByActiveDescCreatedAtAsc(String email);

    boolean existsByEmailAndActiveTrueAndIdNot(String email, UUID id);

    boolean existsByEmailAndActiveTrue(String email);

    /**
     * Finds a company by its Tax Registration Number.
     *
     * @param taxRegistrationNo the tax registration number to search for
     * @return Optional containing the found company, or empty if not found
     */
    Optional<Company> findByTaxRegistrationNo(String taxRegistrationNo);

    /**
     * Finds a company by its Commercial Registration Number.
     *
     * @param commercialRegistrationNo the commercial registration number to search for
     * @return Optional containing the found company, or empty if not found
     */
    Optional<Company> findByCommercialRegistrationNo(String commercialRegistrationNo);

    /**
     * Checks whether a company with the given email exists.
     *
     * @param email the email to check
     * @return true if exists, false otherwise
     */
    boolean existsByEmail(String email);

    /**
     * Checks whether a company with the given Tax Registration Number exists.
     *
     * @param taxRegistrationNo the tax registration number to check
     * @return true if exists, false otherwise
     */
    boolean existsByTaxRegistrationNo(String taxRegistrationNo);

    /**
     * Checks whether a company with the given Commercial Registration Number exists.
     *
     * @param commercialRegistrationNo the commercial registration number to check
     * @return true if exists, false otherwise
     */
    boolean existsByCommercialRegistrationNo(String commercialRegistrationNo);

    /**
     * Finds the currently active company (only one should be active).
     *
     * @return Optional containing the active company, or empty if none found
     */
    Optional<Company> findByActiveTrue();

    /**
     * Checks if any ACTIVE company record exists in the database. Used to
     * enforce the single-company rule.
     * <p>
     * Deliberately filtered to active = true: without this filter, a
     * soft-deleted company row would still count, permanently blocking
     * create() from ever succeeding again (update() also can't reach a
     * soft-deleted row, since getOrThrow() only resolves active rows) —
     * the system would be stuck with no way to have an active company
     * short of manually purging the old row first. Filtering here means
     * soft-deleting the company correctly clears the way for a new one.
     *
     * @return true if at least one ACTIVE company exists, false otherwise
     */
    @Query("SELECT CASE WHEN COUNT(c) > 0 THEN true ELSE false END FROM Company c WHERE c.active = true")
    boolean existsAny();
}