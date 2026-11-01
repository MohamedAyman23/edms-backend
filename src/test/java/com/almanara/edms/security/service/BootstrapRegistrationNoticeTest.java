package com.almanara.edms.security.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;

import com.almanara.edms.security.repository.UserRepository;

/** S3: the startup notice names an open bootstrap registration, and only while no user exists. */
@ExtendWith(OutputCaptureExtension.class)
class BootstrapRegistrationNoticeTest {

    private final UserRepository users = mock(UserRepository.class);
    private final BootstrapRegistrationNotice notice = new BootstrapRegistrationNotice(users);

    @Test
    void anEmptyDatabaseIsReported(CapturedOutput output) {
        when(users.count()).thenReturn(0L);
        notice.warnWhileNoUserExists();
        assertThat(output).contains(BootstrapRegistrationNotice.MARKER + ": no user exists");
    }

    @Test
    void aDatabaseWithUsersIsNotReported(CapturedOutput output) {
        when(users.count()).thenReturn(1L);
        notice.warnWhileNoUserExists();
        assertThat(output).doesNotContain(BootstrapRegistrationNotice.MARKER);
    }

    @Test
    void anUnreadableCountNeverFailsStartup(CapturedOutput output) {
        when(users.count()).thenThrow(new DataAccessResourceFailureException("down"));
        notice.warnWhileNoUserExists();
        assertThat(output).contains(BootstrapRegistrationNotice.MARKER + " check skipped");
    }
}
