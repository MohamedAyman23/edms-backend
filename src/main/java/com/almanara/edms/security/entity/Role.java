package com.almanara.edms.security.entity;

import com.almanara.edms.common.entity.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.HashSet;
import java.util.Set;

@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "roles")
public class Role extends BaseEntity {

    @Column(name = "name", nullable = false, unique = true, length = 50)
    private String name;

    @Column(name = "description", length = 300)
    private String description;

    /**
     * The stable identity of a system role, independent of its display name; null for every custom role. Set only by
     * migrations (V35): never written by the application, and the database refuses any change to it.
     */
    @Setter(lombok.AccessLevel.NONE)
    @Column(name = "system_key", length = 50, insertable = false, updatable = false)
    private String systemKey;

    /**
     * Whether this role may be granted by a caller who only holds
     * onboarding-class permissions (EMPLOYEE_CREATE, etc.).
     *
     * Defaults to {@code false} so every new role — including every custom
     * role — is DENIED for HR onboarding until an administrator explicitly
     * opts it in. Privileged roles (ADMINISTRATOR, AUDITOR, …) must remain
     * false.
     */
    @Column(name = "hr_assignable", nullable = false)
    private boolean hrAssignable = false;

    @ManyToMany(fetch = FetchType.EAGER)
    @JoinTable(
        name = "role_permissions",
        joinColumns = @JoinColumn(name = "role_id"),
        inverseJoinColumns = @JoinColumn(name = "permission_id")
    )
    private Set<Permission> permissions = new HashSet<>();

    public boolean isSystemRole(String key) {
        return systemKey != null && systemKey.equals(key);
    }
}