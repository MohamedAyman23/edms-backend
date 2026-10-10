package com.almanara.edms.audit.aspect;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.time.temporal.Temporal;
import java.time.temporal.TemporalAmount;
import java.util.Date;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

import org.hibernate.Hibernate;

import com.almanara.edms.common.entity.BaseEntity;

/**
 * What an UPDATE / DELETE / PURGE audit row records as the entity's state before the change (BR-041): a flat map of
 * the entity's scalar columns, never the entity itself.
 *
 * <p>Serializing a JPA entity walks its associations, and bidirectional ones (shipment &lt;-&gt; containers /
 * documents) recurse until the stack overflows, which failed the audited mutation with a 500. A snapshot has
 * nothing to recurse into. Allowlist:
 * <ul>
 * <li>scalar fields: primitives and wrappers, strings, enums, UUIDs, numbers, dates and times;</li>
 * <li>a single-valued association as {@code <field>Id} (the foreign key, read without loading the target);</li>
 * <li>nothing else: collections, maps, arrays and other objects (snapshots, typed values, file contents) are left
 * out, and so is any field named like a secret (see {@link #SECRET_NAMES}).</li>
 * </ul>
 */
final class EntityAuditSnapshot {

    /** Never recorded, not even redacted; the audit log redacts the same names in request payloads. */
    private static final Set<String> SECRET_NAMES = Set.of(
            "password", "newpassword", "passwordhash", "tokenhash", "token",
            "secret", "secretkey", "accesskey", "clientsecret");

    private EntityAuditSnapshot() {
    }

    /** {@code null} for no entity (nothing existed before the change). */
    static Map<String, Object> of(Object entity) {
        if (entity == null) {
            return null;
        }
        Object real = Hibernate.unproxy(entity);
        Map<String, Object> snapshot = new TreeMap<>();
        for (Class<?> type = real.getClass(); type != null && type != Object.class; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || Modifier.isTransient(field.getModifiers())
                        || field.isSynthetic() || isSecret(field.getName()) || !field.trySetAccessible()) {
                    continue;
                }
                put(snapshot, field, read(field, real));
            }
        }
        return snapshot;
    }

    private static void put(Map<String, Object> snapshot, Field field, Object value) {
        if (value == null) {
            if (isScalar(field.getType())) {
                snapshot.putIfAbsent(field.getName(), null);
            }
        } else if (isScalar(value.getClass())) {
            snapshot.putIfAbsent(field.getName(), value);
        } else if (value instanceof BaseEntity associated) {
            snapshot.putIfAbsent(field.getName() + "Id", associated.getId()); // getId() does not load a lazy proxy
        }
    }

    private static Object read(Field field, Object entity) {
        try {
            return field.get(entity);
        } catch (IllegalAccessException e) {
            return null;
        }
    }

    private static boolean isSecret(String name) {
        return SECRET_NAMES.contains(name.toLowerCase(Locale.ROOT));
    }

    private static boolean isScalar(Class<?> type) {
        return type.isPrimitive() || Enum.class.isAssignableFrom(type) || Number.class.isAssignableFrom(type)
                || CharSequence.class.isAssignableFrom(type) || Boolean.class == type || Character.class == type
                || UUID.class == type || Temporal.class.isAssignableFrom(type)
                || TemporalAmount.class.isAssignableFrom(type) || Date.class.isAssignableFrom(type);
    }
}
