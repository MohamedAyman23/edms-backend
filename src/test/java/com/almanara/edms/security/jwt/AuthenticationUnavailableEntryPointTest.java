package com.almanara.edms.security.jwt;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.InsufficientAuthenticationException;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class AuthenticationUnavailableEntryPointTest {

    private final JsonMapper jsonMapper = JsonMapper.builder().build();
    private final AuthenticationUnavailableEntryPoint entryPoint = new AuthenticationUnavailableEntryPoint(jsonMapper);

    @Test
    void unavailableBlacklistAnswersServiceUnavailableWithApiError() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/orders");
        request.setAttribute(JwtAuthenticationFilter.AUTH_UNAVAILABLE_ATTRIBUTE, Boolean.TRUE);
        MockHttpServletResponse response = new MockHttpServletResponse();

        entryPoint.commence(request, response, new InsufficientAuthenticationException("anonymous"));

        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(response.getErrorMessage()).isNull(); // written directly, no sendError -> no /error re-dispatch
        assertThat(response.getContentType()).startsWith(MediaType.APPLICATION_JSON_VALUE);
        JsonNode body = jsonMapper.readTree(response.getContentAsString());
        assertThat(body.get("status").asInt()).isEqualTo(503);
        assertThat(body.get("error").asString()).isEqualTo("Service Unavailable");
        assertThat(body.get("path").asString()).isEqualTo("/api/v1/orders");
        assertThat(body.hasNonNull("timestamp")).isTrue();
    }

    @Test
    void withoutTheAttributeAnUnauthenticatedRequestGets401() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/orders");
        MockHttpServletResponse response = new MockHttpServletResponse();

        entryPoint.commence(request, response, new InsufficientAuthenticationException("anonymous"));

        assertThat(response.getStatus()).isEqualTo(401);
    }
}
