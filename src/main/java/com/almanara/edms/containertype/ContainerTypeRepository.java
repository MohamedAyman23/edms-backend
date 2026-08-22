package com.almanara.edms.containertype;

import com.almanara.edms.containertype.entity.ContainerType;
import com.almanara.edms.common.repository.BaseRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface ContainerTypeRepository extends BaseRepository<ContainerType, UUID> {

    /**
     * Finds a container type by its unique code.
     *
     * @param code the code to search for
     * @return Optional containing the found container type, or empty if not found
     */
    Optional<ContainerType> findByCode(String code);

    /**
     * Checks whether a container type with the given code exists.
     *
     * @param code the code to check
     * @return true if exists, false otherwise
     */
    boolean existsByCode(String code);

    /**
     * Checks if the container type has any active containers.
     * Used during deletion to prevent deleting a container type that is still referenced.
     *
     * @param containerTypeId the ID of the container type to check
     * @return true if there are active containers referencing this container type
     */
    @Query("SELECT CASE WHEN COUNT(c) > 0 THEN true ELSE false END " +
            "FROM Container c " +
            "WHERE c.containerType.id = :containerTypeId AND c.active = true")
    boolean hasActiveContainers(@Param("containerTypeId") UUID containerTypeId);
}