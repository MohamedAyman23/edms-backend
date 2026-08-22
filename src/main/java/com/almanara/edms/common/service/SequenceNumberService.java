package com.almanara.edms.common.service;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

@Service
public class SequenceNumberService {

    @PersistenceContext
    private EntityManager entityManager;

    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMdd");

    /**
     * Generates the next sequence number for a given key, using a date-based key.
     * Example key: "document_type_20260818"
     * Returns the next number (starting from 1) and increments it atomically.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public long getNextSequence(String baseKey) {
        String dateStr = LocalDate.now().format(DATE_FORMATTER);
        String key = baseKey + "_" + dateStr;
        return getNextSequenceForKey(key);
    }

    /**
     * Generates the next sequence number for a given exact key.
     * The key is used as-is; no date is appended.
     * Example key: "customer_2608" (for year-month)
     * Returns the next number (starting from 1) and increments it atomically.
     * This method guarantees the sequence never decreases or resets.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public long getNextSequenceForKey(String key) {
        String sql = """
                INSERT INTO sequence_numbers (key, value)
                VALUES (:key, 1)
                ON CONFLICT (key) DO UPDATE
                SET value = sequence_numbers.value + 1
                RETURNING value
                """;

        return ((Number) entityManager.createNativeQuery(sql, Long.class)
                .setParameter("key", key)
                .getSingleResult()).longValue();
    }
}