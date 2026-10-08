package com.almanara.edms.common.filter;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.data.jpa.domain.Specification;

import com.almanara.edms.common.exception.InvalidFilterException;

import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;

/**
 * Builds a type-safe {@link Specification} from user-supplied filter/search query parameters.
 * <p>
 * This is the ONLY place raw request input is translated into a database predicate.
 * Every field name is checked against a per-entity whitelist before it is ever passed
 * to the JPA Criteria API — there is no string-concatenated SQL and no way for a caller
 * to filter on a field the entity's service has not explicitly exposed.
 * <p>
 * Query shape: {@code ?filter=field:op:value&filter=field2:op2:value2&search=free+text}
 * Supported ops: eq, ne, gt, gte, lt, lte, like, in (comma-separated values).
 */
public final class GenericSpecificationBuilder<T> {

    private static final Pattern FILTER_PATTERN = Pattern.compile("^([a-zA-Z0-9_.]+):([a-zA-Z]+):(.+)$");

    private final List<SearchCriteria> criteriaList = new ArrayList<>();
    private final Set<String> allowedFilterFields;
    private final Set<String> allowedSearchFields;

    public GenericSpecificationBuilder(Set<String> allowedFilterFields, Set<String> allowedSearchFields) {
        this.allowedFilterFields = allowedFilterFields;
        this.allowedSearchFields = allowedSearchFields;
    }

    /** Parses raw {@code field:op:value} tokens, validating each field against the filter whitelist. */
    public GenericSpecificationBuilder<T> withFilters(List<String> rawFilters) {
        if (rawFilters == null) {
            return this;
        }
        for (String raw : rawFilters) {
            var matcher = FILTER_PATTERN.matcher(raw.trim());
            if (!matcher.matches()) {
                throw new InvalidFilterException(
                        "Invalid filter syntax: '" + raw + "'. Expected field:op:value");
            }
            String field = matcher.group(1);
            String opCode = matcher.group(2);
            String value = matcher.group(3);

            if (!allowedFilterFields.contains(field)) {
                throw new InvalidFilterException(
                        "Field '" + field + "' is not filterable on this resource. Allowed: " + allowedFilterFields);
            }
            criteriaList.add(new SearchCriteria(field, SearchOperation.fromCode(opCode), value));
        }
        return this;
    }

    /**
     * Builds the final {@link Specification} from the accumulated filters plus an optional
     * free-text search term.
     * <p>
     * Starts from {@link Specification#unrestricted()} rather than
     * {@code Specification.where(null)} — the latter's null-accepting contract was deprecated
     * in Spring Data JPA 3.5 and removed in 4.0 ("no longer want to support null
     * specifications"), and no longer reliably produces a safe no-op specification. Starting
     * from {@code unrestricted()} guarantees this method never returns null, regardless of
     * how many filters/search terms are present.
     */
    public Specification<T> build(String freeTextSearch) {
        Specification<T> spec = Specification.unrestricted();

        for (SearchCriteria criteria : criteriaList) {
            spec = spec.and(toPredicateSpec(criteria));
        }

        if (freeTextSearch != null && !freeTextSearch.isBlank() && !allowedSearchFields.isEmpty()) {
            spec = spec.and(freeTextSpec(freeTextSearch));
        }

        return spec;
    }

    private Specification<T> toPredicateSpec(SearchCriteria criteria) {
        return (root, query, cb) -> buildPredicate(root, cb, criteria);
    }

    private Specification<T> freeTextSpec(String term) {
        return (root, query, cb) -> {
            String likeTerm = "%" + term.toLowerCase() + "%";
            Predicate[] predicates = allowedSearchFields.stream()
                    .map(field -> cb.like(cb.lower(root.get(field).as(String.class)), likeTerm))
                    .toArray(Predicate[]::new);
            return cb.or(predicates);
        };
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private Predicate buildPredicate(Root<T> root, CriteriaBuilder cb, SearchCriteria criteria) {
        Path<?> path = resolvePath(root, criteria.key());
        Class<?> type = path.getJavaType();

        if (criteria.operation() == SearchOperation.IN) {
            List<Object> values = Arrays.stream(criteria.value().split(","))
                    .map(v -> convert(type, v.trim()))
                    .map(Object.class::cast)
                    .toList();
            return path.in(values);
        }

        Object value = convert(type, criteria.value());

        return switch (criteria.operation()) {
            case EQUALS -> cb.equal(path, value);
            case NOT_EQUALS -> cb.notEqual(path, value);
            case LIKE -> cb.like(cb.lower(path.as(String.class)), "%" + criteria.value().toLowerCase() + "%");
            case GREATER_THAN -> cb.greaterThan((Path<Comparable>) path, (Comparable) value);
            case GREATER_THAN_OR_EQUAL -> cb.greaterThanOrEqualTo((Path<Comparable>) path, (Comparable) value);
            case LESS_THAN -> cb.lessThan((Path<Comparable>) path, (Comparable) value);
            case LESS_THAN_OR_EQUAL -> cb.lessThanOrEqualTo((Path<Comparable>) path, (Comparable) value);
            case IN -> throw new IllegalStateException("handled above");
        };
    }

    /**
     * Resolves a whitelisted field name to a path. A dotted name such as {@code customer.id} walks the
     * relation ({@code root.get("customer").get("id")}); Criteria's {@code get()} does not split on dots itself.
     */
    private Path<?> resolvePath(Root<T> root, String key) {
        Path<?> path = root;
        for (String part : key.split("\\.")) {
            path = path.get(part);
        }
        return path;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private Object convert(Class<?> type, String raw) {
        try {
            if (type.equals(String.class)) return raw;
            if (type.equals(UUID.class)) return UUID.fromString(raw);
            if (type.equals(Boolean.class) || type.equals(boolean.class)) return Boolean.valueOf(raw);
            if (type.equals(Integer.class) || type.equals(int.class)) return Integer.valueOf(raw);
            if (type.equals(Long.class) || type.equals(long.class)) return Long.valueOf(raw);
            if (type.equals(java.math.BigDecimal.class)) return new java.math.BigDecimal(raw);
            if (type.equals(Instant.class)) return Instant.parse(raw);
            if (type.equals(LocalDate.class)) return LocalDate.parse(raw);
            if (type.equals(LocalDateTime.class)) return LocalDateTime.parse(raw);
            if (type.isEnum()) return Enum.valueOf((Class<Enum>) type, raw.toUpperCase());
            return raw;
        } catch (java.time.format.DateTimeParseException | IllegalArgumentException e) {
            throw new InvalidFilterException("Cannot convert value '" + raw + "' to type " + type.getSimpleName());
        }
    }
}