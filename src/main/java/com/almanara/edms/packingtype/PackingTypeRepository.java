package com.almanara.edms.packingtype;

import com.almanara.edms.packingtype.entity.PackingType;
import com.almanara.edms.common.repository.BaseRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

/**
 * Repository for PackingType entities.
 */
public interface PackingTypeRepository extends BaseRepository<PackingType, UUID> {

    /**
     * Finds a packing type by its name.
     *
     * @param name the name
     * @return Optional containing the found entity, or empty if not found
     */
    Optional<PackingType> findByName(String name);

    /**
     * Checks whether a packing type with the given name exists.
     *
     * @param name the name
     * @return true if exists, false otherwise
     */
    boolean existsByName(String name);

    /**
     * Checks if the packing type is referenced in any active product.
     * Used during deletion to prevent deleting a packing type that is still in use.
     *
     * @param packingTypeName the name of the packing type
     * @return true if there is at least one active product with this default packing
     */
    @Query("SELECT CASE WHEN COUNT(p) > 0 THEN true ELSE false END " +
            "FROM Product p " +
            "WHERE p.defaultPacking = :packingTypeName AND p.active = true")
    boolean hasActiveProducts(@Param("packingTypeName") String packingTypeName);
}