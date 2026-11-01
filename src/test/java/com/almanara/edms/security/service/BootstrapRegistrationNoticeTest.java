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
    private final BootstrapRegistrationNotice notice = notice(true, "", "", "");

    private BootstrapRegistrationNotice notice(boolean registrationEnabled, String username, String email,
            String password) {
        return new BootstrapRegistrationNotice(users, registrationEnabled, username, email, password);
    }

    @Test
    void disabledRegistrationWithoutABootstrapAdministratorIsAnError(CapturedOutput output) {
        when(users.count()).thenReturn(0L);
        notice(false, "", "", "").warnWhileNoUserExists();
        assertThat(output).contains("ERROR").contains(BootstrapRegistrationNotice.MARKER_NO_ADMINISTRATOR)
                .doesNotContain(BootstrapRegistrationNotice.MARKER + ":");
    }

    @Test
    void disabledRegistrationWithABootstrapAdministratorIsQuiet(CapturedOutput output) {
        when(users.count()).thenReturn(0L);
        notice(false, "root", "root@example.test", "a-strong-password").warnWhileNoUserExists();
        assertThat(output).doesNotContain(BootstrapRegistrationNotice.MARKER)
                .doesNotContain(BootstrapRegistrationNotice.MARKER_NO_ADMINISTRATOR);
    }

    @Test
    void anIncompleteBootstrapAdministratorCountsAsNotConfigured(CapturedOutput output) {
        when(users.count()).thenReturn(0L);
        notice(false, "root", "root@example.test", " ").warnWhileNoUserExists();
        assertThat(output).contains(BootstrapRegistrationNotice.MARKER_NO_ADMINISTRATOR);
    }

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
