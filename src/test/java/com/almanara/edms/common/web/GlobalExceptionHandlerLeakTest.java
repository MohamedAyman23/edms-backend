package com.almanara.edms.common.web;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.common.exception.ConflictException;
import com.almanara.edms.hr.employee.entity.Employee;

/**
 * BR-008: an IllegalArgumentException or IllegalStateException raised by a library, or by code that has not been
 * migrated, gets a generic answer so internal details cannot leak; the domain exceptions carry a message written for
 * the client and keep it. The full message is still logged.
 */
class GlobalExceptionHandlerLeakTest {

    @RestController
    static class Probe {
        @GetMapping("/enum")
        void libraryEnumValueOf() {
            // the JDK message names the enum class: "No enum constant com.almanara...EmployeeStatus.NOT_A_STATUS"
            Employee.EmployeeStatus.valueOf("NOT_A_STATUS");
        }

        @GetMapping("/iae")
        void plainIllegalArgument() {
            throw new IllegalArgumentException("jdbc:postgresql://db.internal:5432/edms failed for /var/app/secret.key");
        }

        @GetMapping("/ise")
        void plainIllegalState() {
            throw new IllegalStateException("com.almanara.edms.internal.Holder in state 7 at /srv/data");
        }

        @GetMapping("/bad")
        void badRequest() {
            throw new BadRequestException("Name is required");
        }

        @GetMapping("/conflict")
        void conflict() {
            throw new ConflictException("The record is already approved");
        }
    }

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new Probe()).setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @Test
    void aLibraryEnumErrorDoesNotRevealTheEnumClass() throws Exception {
        mvc.perform(get("/enum"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(not(containsString("EmployeeStatus"))))
                .andExpect(content().string(not(containsString("com.almanara"))))
                .andExpect(content().string(not(containsString("NOT_A_STATUS"))));
    }

    @Test
    void aPlainIllegalArgumentIsGeneric() throws Exception {
        mvc.perform(get("/iae"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(not(containsString("jdbc"))))
                .andExpect(content().string(not(containsString("secret.key"))));
    }

    @Test
    void aPlainIllegalStateIsGeneric() throws Exception {
        mvc.perform(get("/ise"))
                .andExpect(status().isConflict())
                .andExpect(content().string(not(containsString("com.almanara"))))
                .andExpect(content().string(not(containsString("/srv/data"))));
    }

    @Test
    void theBadRequestMessageIsReturnedAsWritten() throws Exception {
        mvc.perform(get("/bad"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Name is required"));
    }

    @Test
    void theConflictMessageIsReturnedAsWritten() throws Exception {
        mvc.perform(get("/conflict"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("The record is already approved"));
    }
}
