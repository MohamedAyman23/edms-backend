package com.almanara.edms.hr.employee.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.service.SequenceNumberService;
import com.almanara.edms.hr.department.repository.DepartmentRepository;
import com.almanara.edms.hr.employee.dto.EmployeeRequest;
import com.almanara.edms.hr.employee.entity.Employee;
import com.almanara.edms.hr.employee.mapper.EmployeeMapper;
import com.almanara.edms.hr.employee.repository.EmployeeRepository;
import com.almanara.edms.hr.position.repository.PositionRepository;
import com.almanara.edms.security.entity.User;
import com.almanara.edms.security.repository.RoleRepository;
import com.almanara.edms.security.repository.UserRepository;
import com.almanara.edms.security.service.SessionRevocationService;

/** Terminating an employee must end every session of the linked login, not only disable it. */
class EmployeeServiceTerminationSessionTest {

    private final EmployeeRepository repository = mock(EmployeeRepository.class);
    private final UserRepository userRepository = mock(UserRepository.class);
    private final SessionRevocationService sessionRevocationService = mock(SessionRevocationService.class);

    private final UUID employeeId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private final User user = new User();
    private final Employee employee = new Employee();
    private EmployeeService service;

    @BeforeEach
    void setUp() {
        service = spy(new EmployeeService(repository, mock(EmployeeMapper.class), mock(DepartmentRepository.class),
                mock(PositionRepository.class), userRepository, mock(RoleRepository.class),
                mock(PasswordEncoder.class), mock(SequenceNumberService.class), sessionRevocationService,
                mock(AuditLogService.class)));
        doReturn(null).when(service).enrichOne(any());

        user.setId(userId);
        employee.setId(employeeId);
        employee.setUserId(userId);
        employee.setStatus(Employee.EmployeeStatus.ACTIVE);

        when(repository.findById(employeeId)).thenReturn(Optional.of(employee));
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(userRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void terminateDisablesTheLinkedUserAndRevokesAllSessions() {
        service.terminate(employeeId, LocalDate.of(2026, 10, 7), "left");

        assertThat(user.isEnabled()).isFalse();
        assertThat(user.isActive()).isFalse();
        verify(sessionRevocationService).revokeAllSessions(userId);
    }

    @Test
    void updateToTerminatedDisablesTheLinkedUserAndRevokesAllSessions() {
        EmployeeRequest request = mock(EmployeeRequest.class);
        when(request.status()).thenReturn("TERMINATED");

        service.update(employeeId, request);

        assertThat(employee.getStatus()).isEqualTo(Employee.EmployeeStatus.TERMINATED);
        assertThat(user.isEnabled()).isFalse();
        assertThat(user.isActive()).isFalse();
        verify(sessionRevocationService).revokeAllSessions(userId);
    }
}
