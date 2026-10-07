package com.almanara.edms.hr.employee.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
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

class EmployeeServiceCreateLoginTest {

    private final EmployeeRepository repository = mock(EmployeeRepository.class);
    private final EmployeeMapper mapper = mock(EmployeeMapper.class);
    private final UserRepository userRepository = mock(UserRepository.class);
    private final PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);

    @Test
    void createLoginStoresAnUnusableHashedPasswordSoTheInsertSatisfiesNotNull() {
        EmployeeService service = spy(new EmployeeService(repository, mapper, mock(DepartmentRepository.class),
                mock(PositionRepository.class), userRepository, mock(RoleRepository.class), passwordEncoder,
                mock(SequenceNumberService.class), mock(SessionRevocationService.class),
                mock(AuditLogService.class)));
        doReturn(null).when(service).enrichOne(any());
        when(mapper.toEntity(any())).thenReturn(new Employee());
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(userRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(passwordEncoder.encode(any())).thenReturn("{encoded}");

        service.create(request());

        ArgumentCaptor<String> raw = ArgumentCaptor.forClass(String.class);
        verify(passwordEncoder).encode(raw.capture());
        assertThat(raw.getValue()).hasSize(64).matches("[0-9a-f]{64}");

        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(saved.capture());
        User user = saved.getValue();
        assertThat(user.getPasswordHash()).isEqualTo("{encoded}");
        assertThat(user.getEmail()).isEqualTo("jane@example.test"); // from the HR record, not loginEmail
        assertThat(user.getUsername()).isEqualTo("jane");
        assertThat(user.isEnabled()).isTrue();
        assertThat(user.isActive()).isTrue();
        assertThat(user.getRoles()).isEmpty();
    }

    @Test
    void eachLoginGetsADifferentRandomSecret() {
        EmployeeService service = spy(new EmployeeService(repository, mapper, mock(DepartmentRepository.class),
                mock(PositionRepository.class), userRepository, mock(RoleRepository.class), passwordEncoder,
                mock(SequenceNumberService.class), mock(SessionRevocationService.class),
                mock(AuditLogService.class)));
        doReturn(null).when(service).enrichOne(any());
        when(mapper.toEntity(any())).thenAnswer(inv -> new Employee());
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(userRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(passwordEncoder.encode(any())).thenReturn("{encoded}");

        service.create(request());
        service.create(request());

        ArgumentCaptor<String> raw = ArgumentCaptor.forClass(String.class);
        verify(passwordEncoder, org.mockito.Mockito.times(2)).encode(raw.capture());
        assertThat(raw.getAllValues().get(0)).isNotEqualTo(raw.getAllValues().get(1));
    }

    private static EmployeeRequest request() {
        return new EmployeeRequest(
                "EMP-900", "Jane", "Doe", null, null, null, null, null, null, null,
                "jane@example.test", null, null, null,
                LocalDate.of(2026, 1, 1), null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null,
                true, "Jane", "other@example.test", null);
    }
}
