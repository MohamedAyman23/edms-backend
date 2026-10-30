package com.almanara.edms.common.web;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.SQLException;

import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Spec 015 FR-N21: only the document-number and DASHED numbering-code unique indexes are recognized number conflicts
 * (409, without echoing the value); every other integrity violation keeps its answer (400).
 */
class GlobalExceptionHandlerNumberConflictTest {

    private static final String SECRET_NUMBER = "CI-202610-00042";

    private static String pgMessage(String index) {
        return "ERROR: duplicate key value violates unique constraint \"" + index + "\"\n"
                + "  Detail: Key (document_number)=(" + SECRET_NUMBER + ") already exists.";
    }

    @RestController
    static class Probe {
        @PostMapping("/probe/message")
        ResponseEntity<String> byMessage(@RequestParam String index, @RequestParam String state) {
            throw new DataIntegrityViolationException("could not execute statement",
                    new SQLException(pgMessage(index), state));
        }

        @PostMapping("/probe/hibernate")
        ResponseEntity<String> byHibernate(@RequestParam String index) {
            SQLException sql = new SQLException(pgMessage(index), "23505");
            throw new DataIntegrityViolationException("could not execute statement",
                    new ConstraintViolationException("could not execute statement", sql, index));
        }
    }

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new Probe()).setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @Test
    void aLostRaceForADocumentNumberIsAConflict() throws Exception {
        mvc.perform(post("/probe/message").param("index", "generated_documents_document_number_key")
                .param("state", "23505"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Document number already exists"))
                .andExpect(content().string(not(containsString(SECRET_NUMBER))));
    }

    @Test
    void theDocumentNumberIndexIsAlsoRecognisedFromHibernatesConstraintViolation() throws Exception {
        mvc.perform(post("/probe/hibernate").param("index", "edms.generated_documents_document_number_key"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Document number already exists"));
    }

    @Test
    void aTakenDashedCodeIsAConflict() throws Exception {
        mvc.perform(post("/probe/hibernate").param("index", "uk_numbering_dashed_code"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Another DASHED numbering configuration already uses this code"));
    }

    @Test
    void anyOtherIntegrityViolationKeepsItsAnswer() throws Exception {
        mvc.perform(post("/probe/message").param("index", "generated_documents_pkey").param("state", "23505"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Data integrity constraint violated"));
        // the right name but not a unique violation (e.g. a check or foreign-key failure): not a number conflict
        mvc.perform(post("/probe/message").param("index", "generated_documents_document_number_key")
                .param("state", "23503"))
                .andExpect(status().isBadRequest());
    }
}
