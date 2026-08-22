package com.almanara.edms.inspectioncompany;

import com.almanara.edms.inspectioncompany.entity.InspectionCompany;
import com.almanara.edms.common.repository.BaseRepository;

import java.util.Optional;
import java.util.UUID;

/**
 * Repository for InspectionCompany entities.
 */
public interface InspectionCompanyRepository extends BaseRepository<InspectionCompany, UUID> {

    /**
     * Finds an inspection company by its name.
     *
     * @param name the name
     * @return Optional containing the found entity, or empty if not found
     */
    Optional<InspectionCompany> findByName(String name);

    /**
     * Checks whether an inspection company with the given name exists.
     *
     * @param name the name
     * @return true if exists, false otherwise
     */
    boolean existsByName(String name);

    /**
     * Note: The method hasActiveReferences() that previously existed here has been removed.
     * Reference validation for documents is now handled by DocumentSelectionRepository.existsInNonCompletedDocument().
     */
}