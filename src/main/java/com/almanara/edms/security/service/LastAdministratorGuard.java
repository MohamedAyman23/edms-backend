package com.almanara.edms.security.service;

import java.util.UUID;

import com.almanara.edms.common.exception.ConflictException;
import com.almanara.edms.security.repository.RoleRepository;
import com.almanara.edms.security.repository.UserRepository;

/**
 * S2: the system can never be left without an active administrator (a user who is not soft-deleted, enabled, not
 * locked and assigned the ADMINISTRATOR system role). Called by every operation that may take that status away from a
 * user (soft delete, disable, lock, losing the system role, termination of the linked employee), in the operation's
 * transaction (the row lock needs one; every caller is {@code @Transactional}) and before it changes anything.
 * <p>
 * Concurrency: the check takes the system role's row lock first (the lock bootstrap registration also takes), so two
 * such operations run one after the other; the counts that follow are new statements under READ COMMITTED and see the
 * other operation's committed result. Two administrators disabling each other at once therefore leave one of them.
 * Taking the lock before any entity is changed keeps the lock order fixed (role row, then user rows): no auto-flush of
 * a user row can come first.
 */
public final class LastAdministratorGuard {

    private LastAdministratorGuard() {
    }

    /**
     * Refuses (409) when {@code userId} is currently an active administrator and no other active administrator exists.
     * A missing system role (never after V35) leaves nothing to protect.
     */
    public static void assertNotLastActiveAdministrator(UserRepository users, RoleRepository roles, UUID userId) {
        if (roles.findBySystemKeyForUpdate(RoleService.ADMINISTRATOR_SYSTEM_KEY).isEmpty()) {
            return;
        }
        if (users.isActiveAdministrator(RoleService.ADMINISTRATOR_SYSTEM_KEY, userId)
                && users.countOtherActiveAdministrators(RoleService.ADMINISTRATOR_SYSTEM_KEY, userId) == 0) {
            throw new ConflictException("This is the last active administrator: it can't be deleted, disabled, "
                    + "locked or removed from the " + RoleService.ADMINISTRATOR_SYSTEM_KEY + " role until another "
                    + "active administrator exists.");
        }
    }
}
