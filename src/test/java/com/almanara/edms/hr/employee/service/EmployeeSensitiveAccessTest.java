package com.almanara.edms.hr.employee.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class EmployeeSensitiveAccessTest {

    private void signInWith(String... authorities) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "user", null, List.of(authorities).stream().map(SimpleGrantedAuthority::new).toList()));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void employeeReadAloneIsNotEnough() {
        signInWith("EMPLOYEE_READ", "EMPLOYEE_UPDATE");
        assertThat(EmployeeService.canReadSensitive()).isFalse();
    }

    @Test
    void sensitiveAuthorityGrantsAccess() {
        signInWith("EMPLOYEE_READ", "EMPLOYEE_SENSITIVE_READ");
        assertThat(EmployeeService.canReadSensitive()).isTrue();
    }

    @Test
    void anonymousHasNoAccess() {
        assertThat(EmployeeService.canReadSensitive()).isFalse();
    }
}
