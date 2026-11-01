package com.almanara.edms.security.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.almanara.edms.common.web.GlobalExceptionHandler;
import com.almanara.edms.security.entity.User;
import com.almanara.edms.security.mapper.UserMapperImpl;
import com.almanara.edms.security.repository.RoleRepository;
import com.almanara.edms.security.repository.UserRepository;
import com.almanara.edms.security.service.SessionRevocationService;
import com.almanara.edms.security.service.UserService;

/** AUTH-06: HTTP contract of the password field on POST (required) and PUT (optional, min 8 when given). */
class UserControllerPasswordTest {

    private final UUID id = UUID.randomUUID();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        UserRepository repository = mock(UserRepository.class);
        User existing = new User();
        existing.setId(id);
        existing.setActive(true);
        existing.setUsername("jane");
        existing.setEmail("jane@example.test");
        existing.setFullName("Jane");
        existing.setPasswordHash("old-hash");
        when(repository.findById(id)).thenReturn(Optional.of(existing));
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        UserService service = new UserService(repository, new UserMapperImpl(), mock(RoleRepository.class),
                mock(PasswordEncoder.class), mock(SessionRevocationService.class),
                mock(com.almanara.edms.audit.service.AuditLogService.class));
        mvc = MockMvcBuilders.standaloneSetup(new UserController(service))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    private static final String WITHOUT_PASSWORD =
            "{\"username\":\"jane\",\"email\":\"jane@example.test\",\"fullName\":\"Jane Updated\"}";

    private static String withPassword(String password) {
        return "{\"username\":\"jane\",\"email\":\"jane@example.test\",\"fullName\":\"Jane Updated\",\"password\":\""
                + password + "\"}";
    }

    @Test
    void putWithoutPasswordIsAccepted() throws Exception {
        mvc.perform(put("/api/v1/users/" + id).contentType(MediaType.APPLICATION_JSON).content(WITHOUT_PASSWORD))
                .andExpect(status().isOk());
    }

    @Test
    void putWithShortPasswordIsRejected() throws Exception {
        mvc.perform(put("/api/v1/users/" + id).contentType(MediaType.APPLICATION_JSON).content(withPassword("short")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void putWithValidPasswordIsAccepted() throws Exception {
        mvc.perform(put("/api/v1/users/" + id).contentType(MediaType.APPLICATION_JSON)
                .content(withPassword("a-valid-password")))
                .andExpect(status().isOk());
    }

    @Test
    void postWithoutPasswordIsRejected() throws Exception {
        mvc.perform(post("/api/v1/users").contentType(MediaType.APPLICATION_JSON).content(WITHOUT_PASSWORD))
                .andExpect(status().isBadRequest());
    }
}
