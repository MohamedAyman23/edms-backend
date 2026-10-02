package com.almanara.edms.security.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.almanara.edms.common.entity.UserStatus;
import com.almanara.edms.security.dto.UserRequest;
import com.almanara.edms.security.entity.Role;
import com.almanara.edms.security.entity.User;

/** AUTH-06: an update that omits the optional userStatus must not null the NOT NULL column. */
class UserMapperTest {

    private final UserMapper mapper = new UserMapperImpl();

    @ParameterizedTest
    @EnumSource(UserStatus.class)
    void omittedUserStatusKeepsTheCurrentValue(UserStatus current) {
        User user = existingUser(current);

        mapper.updateEntityFromRequest(request(null), user);

        assertThat(user.getUserStatus()).isEqualTo(current);
    }

    @Test
    void suppliedUserStatusIsStillApplied() {
        User user = existingUser(UserStatus.ACTIVE);

        mapper.updateEntityFromRequest(request("INACTIVE"), user);

        assertThat(user.getUserStatus()).isEqualTo(UserStatus.INACTIVE);
    }

    @Test
    void otherRequestFieldsApplyAndServiceManagedFieldsAreUntouched() {
        User user = existingUser(UserStatus.ACTIVE);
        Role role = new Role();
        user.setRoles(new HashSet<>(java.util.List.of(role)));

        mapper.updateEntityFromRequest(request(null), user);

        assertThat(user.getUsername()).isEqualTo("new-name");
        assertThat(user.getEmail()).isEqualTo("new@example.test");
        assertThat(user.getFullName()).isEqualTo("New Name");
        assertThat(user.getPasswordHash()).isEqualTo("existing-hash"); // handled by the service, never by the mapper
        assertThat(user.getRoles()).containsExactly(role);
        assertThat(user.isEnabled()).isTrue();
    }

    private static User existingUser(UserStatus status) {
        User user = new User();
        user.setUsername("old-name");
        user.setEmail("old@example.test");
        user.setFullName("Old Name");
        user.setPasswordHash("existing-hash");
        user.setUserStatus(status);
        return user;
    }

    private static UserRequest request(String userStatus) {
        return new UserRequest("new-name", "new@example.test", "Pass-word-1!", "New Name", userStatus, null);
    }
}
