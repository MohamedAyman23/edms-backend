package com.almanara.edms.common.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.NoSuchFileException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.almanara.edms.file.exception.StorageObjectNotFoundException;

/** F6: the catch-all handler logs a storage-identifying failure by class names only; the response is unchanged. */
class GlobalExceptionHandlerStorageLogTest {

    private static final String SECRET = "secret-KEY-123";

    @RestController
    static class Probe {
        @GetMapping("/missing")
        void storageObjectMissing() {
            throw new StorageObjectNotFoundException("generated/" + SECRET + "/doc.pdf", null);
        }

        @GetMapping("/nio")
        void wrappedNioFailure() {
            throw new RuntimeException("storage read failed", new NoSuchFileException("/data/" + SECRET + "/x.pdf"));
        }

        @GetMapping("/boom")
        void plainFailure() {
            throw new RuntimeException("boom");
        }
    }

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new Probe()).setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @Test
    void aMissingStorageObjectIsLoggedByClassOnlyAndAnswersAsBefore() throws Exception {
        try (CapturedLogs logs = new CapturedLogs(GlobalExceptionHandler.class)) {
            mvc.perform(get("/missing"))
                    .andExpect(status().isInternalServerError())
                    .andExpect(jsonPath("$.message").value("Unexpected error occurred"));

            assertThat(logs.eventCount()).isEqualTo(1);
            assertThat(logs.text()).doesNotContain(SECRET).contains("StorageObjectNotFoundException");
        }
    }

    @Test
    void aWrappedNioFailureIsLoggedByClassOnlyAndAnswersAsBefore() throws Exception {
        try (CapturedLogs logs = new CapturedLogs(GlobalExceptionHandler.class)) {
            mvc.perform(get("/nio"))
                    .andExpect(status().isInternalServerError())
                    .andExpect(jsonPath("$.message").value("Unexpected error occurred"));

            assertThat(logs.text()).doesNotContain(SECRET).contains("RuntimeException <- NoSuchFileException");
        }
    }

    @Test
    void aPlainFailureStillLogsItsStackTrace() throws Exception {
        try (CapturedLogs logs = new CapturedLogs(GlobalExceptionHandler.class)) {
            mvc.perform(get("/boom")).andExpect(status().isInternalServerError());

            assertThat(logs.text()).contains("boom").contains("GlobalExceptionHandlerStorageLogTest");
        }
    }
}
