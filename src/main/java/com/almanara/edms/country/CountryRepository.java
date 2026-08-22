package com.almanara.edms.country;

import com.almanara.edms.country.entity.Country;
import com.almanara.edms.common.repository.BaseRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

/**
 * Repository for Country entities.
 */
public interface CountryRepository extends BaseRepository<Country, UUID> {

        /**
         * Finds a country by its full name.
         *
         * @param name the country name
         * @return Optional containing the found country, or empty if not found
         */
        Optional<Country> findByName(String name);

        /**
         * Finds a country by its ISO code.
         *
         * @param isoCode the ISO code (e.g., "EGY")
         * @return Optional containing the found country, or empty if not found
         */
        Optional<Country> findByIsoCode(String isoCode);

        /**
         * Checks whether a country with the given name exists.
         *
         * @param name the country name
         * @return true if exists, false otherwise
         */
        boolean existsByName(String name);

        /**
         * Checks whether a country with the given ISO code exists.
         *
         * @param isoCode the ISO code
         * @return true if exists, false otherwise
         */
        boolean existsByIsoCode(String isoCode);

        /**
         * Checks if the country has any active customers.
         * Used during deletion to prevent deleting a country that is still referenced.
         *
         * @param countryName the name of the country
         * @return true if there is at least one active customer with this country
         */
        @Query("SELECT CASE WHEN COUNT(c) > 0 THEN true ELSE false END " +
                        "FROM Customer c " +
                        "WHERE c.country = :countryName AND c.active = true")
        boolean hasActiveCustomers(@Param("countryName") String countryName);

        /**
         * Checks if the country has any active ports.
         * Used during deletion to prevent deleting a country that is still referenced.
         *
         * @param countryName the name of the country
         * @return true if there is at least one active port with this country
         */
        @Query("SELECT CASE WHEN COUNT(p) > 0 THEN true ELSE false END " +
                        "FROM Port p " +
                        "WHERE p.country = :countryName AND p.active = true")
        boolean hasActivePorts(@Param("countryName") String countryName);
}