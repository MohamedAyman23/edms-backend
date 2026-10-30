package com.almanara.edms.common.dto;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.ResolvableType;
import org.springframework.core.type.filter.AssignableTypeFilter;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToOne;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.groups.Default;

import com.almanara.edms.certificatetype.CertificateTypeMapper;
import com.almanara.edms.certificatetype.dto.CertificateTypeRequest;
import com.almanara.edms.certificatetype.entity.CertificateType;
import com.almanara.edms.common.entity.UserStatus;
import com.almanara.edms.document.numbering.NumberingConfigurationMapper;
import com.almanara.edms.document.numbering.dto.NumberingConfigurationRequest;
import com.almanara.edms.document.numbering.entity.NumberingConfiguration;

/**
 * E2E-F5: a PUT that omits an optional field must not change a NOT NULL column (CLAUDE.md mapper rule): neither null
 * it nor reset it to a default. For every generated {@link EntityMapper}, an entity whose NOT NULL columns and required
 * associations hold non-default values is updated from a request whose components are all null; each such field must
 * keep exactly its value. A field whose request component (same name, or {@code <name>Id} for an association) is
 * required on every request is left to bean validation; a constraint limited to a validation group does not count.
 * A NOT NULL field of a type the guard cannot seed fails the test instead of being skipped.
 * Not covered: columns that are NOT NULL only in the database, and request components named unlike their field.
 */
class EntityMapperNotNullUpdateGuardTest {

    static Stream<Class<?>> mapperImplementations() {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AssignableTypeFilter(EntityMapper.class));
        return scanner.findCandidateComponents("com.almanara.edms").stream()
                .<Class<?>>map(bd -> load(bd.getBeanClassName()))
                .filter(c -> !c.isInterface() && !Modifier.isAbstract(c.getModifiers()));
    }

    @Test
    void theScanFindsTheGeneratedMappers() {
        assertThat(mapperImplementations().count()).isGreaterThanOrEqualTo(40);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("mapperImplementations")
    @SuppressWarnings({ "unchecked", "rawtypes" })
    void anOmittedOptionalFieldNeverChangesANotNullColumn(Class<?> implementation) throws Exception {
        ResolvableType type = ResolvableType.forClass(implementation).as(EntityMapper.class);
        Class<?> entityType = type.getGeneric(0).resolve();
        Class<?> requestType = type.getGeneric(2).resolve();
        EntityMapper mapper = (EntityMapper) instantiateMapper(implementation);
        Map<String, Boolean> optional = optionalComponents(requestType);

        Object entity = newInstance(entityType);
        Map<Field, Object> seeded = new LinkedHashMap<>();
        List<String> unseedable = new ArrayList<>();
        for (Field f : notNullFields(entityType)) {
            if (Boolean.FALSE.equals(optional.get(f.getName()))
                    || (isAssociation(f) && Boolean.FALSE.equals(optional.get(f.getName() + "Id")))) {
                continue;
            }
            Object value = nonDefault(f.getType(), f.get(entity));
            if (value == null) {
                unseedable.add(f.getName() + " (" + f.getType().getSimpleName() + ")");
                continue;
            }
            f.set(entity, value);
            seeded.put(f, value);
        }
        assertThat(unseedable).as("NOT NULL fields of %s the guard cannot seed; extend nonDefault()",
                entityType.getSimpleName()).isEmpty();

        mapper.updateEntityFromRequest(allNullRequest(requestType), entity);

        List<String> changed = new ArrayList<>();
        for (Map.Entry<Field, Object> e : seeded.entrySet()) {
            Object after = e.getKey().get(entity);
            if (after != e.getValue() && !Objects.deepEquals(after, e.getValue())) {
                changed.add(e.getKey().getName() + ": " + e.getValue() + " -> " + after);
            }
        }
        assertThat(changed).as("NOT NULL fields changed by %s when the request omits them",
                implementation.getSimpleName()).isEmpty();
    }

    /** Review R20: an omitted (null or blank) reset policy became NEVER, so a PUT silently reset the series. */
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = { "", "  " })
    void anOmittedResetPolicyKeepsTheStoredOne(String omitted) {
        NumberingConfiguration config = new NumberingConfiguration();
        config.setResetPolicy(NumberingConfiguration.ResetPolicy.MONTHLY);
        Mappers.getMapper(NumberingConfigurationMapper.class).updateEntityFromRequest(
                new NumberingConfigurationRequest(UUID.randomUUID(), "P", null, null, null, omitted, null), config);
        assertThat(config.getResetPolicy()).isEqualTo(NumberingConfiguration.ResetPolicy.MONTHLY);
    }

    @Test
    void aProvidedValueIsStillApplied() {
        CertificateType type = new CertificateType();
        Mappers.getMapper(CertificateTypeMapper.class)
                .updateEntityFromRequest(new CertificateTypeRequest("n", null, "INACTIVE"), type);
        assertThat(type.getUserStatus()).isEqualTo(UserStatus.INACTIVE);

        NumberingConfiguration config = new NumberingConfiguration();
        Mappers.getMapper(NumberingConfigurationMapper.class).updateEntityFromRequest(
                new NumberingConfigurationRequest(UUID.randomUUID(), "P", null, 7L, 3, "yearly", null), config);
        assertThat(config.getSequenceStart()).isEqualTo(7L);
        assertThat(config.getPadding()).isEqualTo(3);
        assertThat(config.getResetPolicy()).isEqualTo(NumberingConfiguration.ResetPolicy.YEARLY);
    }

    // ---------------------------------------------------------------- helpers

    private static Class<?> load(String name) {
        try {
            return Class.forName(name);
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException(e);
        }
    }

    /** MapStruct implementation, with any mapper it uses wired in (field or constructor injection). */
    private static Object instantiateMapper(Class<?> implementation) throws Exception {
        Constructor<?> ctor = implementation.getDeclaredConstructors()[0];
        for (Constructor<?> c : implementation.getDeclaredConstructors()) {
            if (c.getParameterCount() > ctor.getParameterCount()) {
                ctor = c;
            }
        }
        ctor.setAccessible(true);
        Object[] args = new Object[ctor.getParameterCount()];
        for (int i = 0; i < args.length; i++) {
            args[i] = usedMapper(ctor.getParameterTypes()[i]);
        }
        Object mapper = ctor.newInstance(args);
        for (Class<?> c = implementation; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) {
                    continue;
                }
                f.setAccessible(true);
                if (f.get(mapper) == null) {
                    Object used = usedMapper(f.getType());
                    if (used != null) {
                        f.set(mapper, used);
                    }
                }
            }
        }
        return mapper;
    }

    /** {@link Mapper} has CLASS retention, so a used mapper is recognised by its generated implementation. */
    private static Object usedMapper(Class<?> type) throws Exception {
        if (!type.isInterface()) {
            return null;
        }
        try {
            return instantiateMapper(Class.forName(type.getName() + "Impl"));
        } catch (ClassNotFoundException e) {
            return null;
        }
    }

    private static Object newInstance(Class<?> type) throws Exception {
        Constructor<?> ctor = type.getDeclaredConstructor();
        ctor.setAccessible(true);
        return ctor.newInstance();
    }

    /** NOT NULL columns (primitives included) and required associations. */
    private static List<Field> notNullFields(Class<?> entityType) {
        List<Field> fields = new ArrayList<>();
        for (Class<?> c = entityType; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) {
                    continue;
                }
                Column column = f.getAnnotation(Column.class);
                JoinColumn join = f.getAnnotation(JoinColumn.class);
                ManyToOne manyToOne = f.getAnnotation(ManyToOne.class);
                OneToOne oneToOne = f.getAnnotation(OneToOne.class);
                if ((column != null && !column.nullable()) || (join != null && !join.nullable())
                        || (manyToOne != null && !manyToOne.optional()) || (oneToOne != null && !oneToOne.optional())) {
                    f.setAccessible(true);
                    fields.add(f);
                }
            }
        }
        return fields;
    }

    private static boolean isAssociation(Field f) {
        return f.isAnnotationPresent(ManyToOne.class) || f.isAnnotationPresent(OneToOne.class)
                || f.isAnnotationPresent(JoinColumn.class);
    }

    /** Request component name -> true when it is not required on every request. */
    private static Map<String, Boolean> optionalComponents(Class<?> requestType) {
        Map<String, Boolean> result = new HashMap<>();
        if (requestType.isRecord()) {
            for (RecordComponent rc : requestType.getRecordComponents()) {
                result.put(rc.getName(), !alwaysRequired(rc.getAccessor()));
            }
        } else {
            for (Field f : requestType.getDeclaredFields()) {
                result.put(f.getName(), !alwaysRequired(f));
            }
        }
        return result;
    }

    /** A not-null constraint of the default group; one limited to another group is conditional. */
    private static boolean alwaysRequired(AnnotatedElement element) {
        NotNull notNull = element.getAnnotation(NotNull.class);
        NotBlank notBlank = element.getAnnotation(NotBlank.class);
        NotEmpty notEmpty = element.getAnnotation(NotEmpty.class);
        return (notNull != null && defaultGroup(notNull.groups()))
                || (notBlank != null && defaultGroup(notBlank.groups()))
                || (notEmpty != null && defaultGroup(notEmpty.groups()));
    }

    private static boolean defaultGroup(Class<?>[] groups) {
        return groups.length == 0 || Arrays.asList(groups).contains(Default.class);
    }

    private static Object allNullRequest(Class<?> requestType) throws Exception {
        if (!requestType.isRecord()) {
            return newInstance(requestType);
        }
        RecordComponent[] components = requestType.getRecordComponents();
        Class<?>[] types = new Class<?>[components.length];
        Object[] args = new Object[components.length];
        for (int i = 0; i < components.length; i++) {
            types[i] = components[i].getType();
            args[i] = types[i].isPrimitive() ? primitiveDefault(types[i]) : null;
        }
        Constructor<?> ctor = requestType.getDeclaredConstructor(types);
        ctor.setAccessible(true);
        return ctor.newInstance(args);
    }

    private static Object primitiveDefault(Class<?> type) {
        if (type == boolean.class) {
            return false;
        }
        if (type == char.class) {
            return '\0';
        }
        if (type == long.class) {
            return 0L;
        }
        if (type == double.class) {
            return 0d;
        }
        if (type == float.class) {
            return 0f;
        }
        if (type == short.class) {
            return (short) 0;
        }
        if (type == byte.class) {
            return (byte) 0;
        }
        return 0;
    }

    /**
     * A value that differs from the entity's own default (the field's current value), so a mapper that resets the
     * field to that default is caught too. Null for a type the guard does not know.
     */
    private static Object nonDefault(Class<?> type, Object current) throws Exception {
        if (type == String.class) {
            return "guard-seed";
        }
        if (type.isEnum()) {
            Object[] constants = type.getEnumConstants();
            for (int i = constants.length - 1; i >= 0; i--) {
                if (constants[i] != current) {
                    return constants[i];
                }
            }
            return constants[0];
        }
        if (type == Integer.class || type == int.class) {
            return 7;
        }
        if (type == Long.class || type == long.class) {
            return 7L;
        }
        if (type == Short.class || type == short.class) {
            return (short) 7;
        }
        if (type == Double.class || type == double.class) {
            return 7.5d;
        }
        if (type == Boolean.class || type == boolean.class) {
            return !Boolean.TRUE.equals(current);
        }
        if (type == BigDecimal.class) {
            return new BigDecimal("7.5");
        }
        if (type == LocalDate.class) {
            return LocalDate.of(2026, 7, 7);
        }
        if (type == LocalDateTime.class) {
            return LocalDateTime.of(2026, 7, 7, 7, 7);
        }
        if (type == Instant.class) {
            return Instant.ofEpochSecond(7);
        }
        if (type == OffsetDateTime.class) {
            return OffsetDateTime.of(2026, 7, 7, 7, 7, 0, 0, ZoneOffset.UTC);
        }
        if (type == UUID.class) {
            return UUID.randomUUID();
        }
        if (type == Map.class) {
            return new HashMap<>(Map.of("guard", "seed"));
        }
        if (type == List.class) {
            return new ArrayList<>(List.of("guard-seed"));
        }
        if (type == byte[].class) {
            return new byte[] { 7 };
        }
        if (type.isAnnotationPresent(Entity.class)) {
            return newInstance(type);
        }
        return null;
    }
}
