package com.almanara.edms.security.jwt;

import java.io.IOException;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.authentication.Http403ForbiddenEntryPoint;
import org.springframework.stereotype.Component;

import com.almanara.edms.common.dto.ApiError;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import tools.jackson.databind.json.JsonMapper;

/**
 * Answers 503 (ApiError JSON) when the request is unauthenticated only because the token blacklist could not be
 * checked; otherwise keeps Spring Security's default 403. Writes the body directly: sendError would re-dispatch to
 * /error, which is itself secured and would turn the answer back into a 403.
 */
@Component
@RequiredArgsConstructor
public class AuthenticationUnavailableEntryPoint implements AuthenticationEntryPoint {

    private final AuthenticationEntryPoint fallback = new Http403ForbiddenEntryPoint();
    private final JsonMapper jsonMapper;

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response,
            AuthenticationException authException) throws IOException, ServletException {
        if (request.getAttribute(JwtAuthenticationFilter.AUTH_UNAVAILABLE_ATTRIBUTE) == null) {
            fallback.commence(request, response, authException);
            return;
        }
        HttpStatus status = HttpStatus.SERVICE_UNAVAILABLE;
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        jsonMapper.writeValue(response.getOutputStream(), ApiError.of(status.value(), status.getReasonPhrase(),
                "Authentication is temporarily unavailable, please try again", request.getRequestURI()));
    }
}
