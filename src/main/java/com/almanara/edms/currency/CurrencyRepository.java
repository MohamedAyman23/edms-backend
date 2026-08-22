package com.almanara.edms.currency;

import com.almanara.edms.currency.entity.Currency;
import com.almanara.edms.common.repository.BaseRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

/**
 * Repository for Currency entities.
 */
public interface CurrencyRepository extends BaseRepository<Currency, UUID> {

        /**
         * Finds a currency by its ISO code.
         *
         * @param code the currency code
         * @return Optional containing the found currency, or empty if not found
         */
        Optional<Currency> findByCode(String code);

        /**
         * Finds a currency by its name.
         *
         * @param name the currency name
         * @return Optional containing the found currency, or empty if not found
         */
        Optional<Currency> findByName(String name);

        /**
         * Checks whether a currency with the given code exists.
         *
         * @param code the currency code
         * @return true if exists, false otherwise
         */
        boolean existsByCode(String code);

        /**
         * Checks whether a currency with the given name exists.
         *
         * @param name the currency name
         * @return true if exists, false otherwise
         */
        boolean existsByName(String name);

        /**
         * Checks if the currency has any active customers that use it as their
         * preferred currency.
         * Used during deletion to prevent deleting a currency that is still referenced.
         *
         * @param currencyCode the currency code
         * @return true if there is at least one active customer with this preferred
         *         currency
         */
        @Query("SELECT CASE WHEN COUNT(c) > 0 THEN true ELSE false END " +
                        "FROM Customer c " +
                        "WHERE c.preferredCurrency = :currencyCode AND c.active = true")
        boolean hasActiveCustomers(@Param("currencyCode") String currencyCode);
}