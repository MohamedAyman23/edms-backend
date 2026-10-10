package com.almanara.edms.hr.employee.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.common.service.SequenceNumberService;
import com.almanara.edms.hr.department.repository.DepartmentRepository;
import com.almanara.edms.hr.employee.dto.EmployeeRequest;
import com.almanara.edms.hr.employee.entity.Employee;
import com.almanara.edms.hr.employee.mapper.EmployeeMapper;
import com.almanara.edms.hr.employee.repository.EmployeeRepository;
import com.almanara.edms.hr.position.repository.PositionRepository;
import com.almanara.edms.security.repository.RoleRepository;
import com.almanara.edms.security.repository.UserRepository;
import com.almanara.edms.security.service.SessionRevocationService;

/** BR-008: an unknown employee status is a client error whose message does not name internal classes. */
class EmployeeServiceStatusValidationTest {

    private final EmployeeRepository repository = mock(EmployeeRepository.class);
    private final EmployeeMapper mapper = mock(EmployeeMapper.class);

    private EmployeeService service() {
        EmployeeService service = spy(new EmployeeService(repository, mapper, mock(DepartmentRepository.class),
                mock(PositionRepository.class), mock(UserRepository.class), mock(RoleRepository.class),
                mock(PasswordEncoder.class), mock(SequenceNumberService.class), mock(SessionRevocationService.class),
                mock(AuditLogService.class)));
        doReturn(null).when(service).enrichOne(any());
        return service;
    }

    private static EmployeeRequest requestWithStatus(String status) {
        EmployeeRequest request = mock(EmployeeRequest.class);
        when(request.employeeCode()).thenReturn("EMP-900");
        when(request.status()).thenReturn(status);
        return request;
    }

    @Test
    void createWithAnUnknownStatusIsABadRequestThatDoesNotNameTheEnum() {
        when(mapper.toEntity(any())).thenReturn(new Employee());

        assertThatThrownBy(() -> service().create(requestWithStatus("bogus")))
                .isInstanceOf(BadRequestException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("EmployeeStatus").doesNotContain("com.almanara"));
    }

    @Test
    void updateWithAnUnknownStatusIsABadRequestThatDoesNotNameTheEnum() {
        UUID id = UUID.randomUUID();
        when(repository.findById(id)).thenReturn(Optional.of(new Employee()));

        assertThatThrownBy(() -> service().update(id, requestWithStatus("bogus")))
                .isInstanceOf(BadRequestException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("EmployeeStatus").doesNotContain("com.almanara"));
    }
}
