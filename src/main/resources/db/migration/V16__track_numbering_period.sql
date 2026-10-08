-- Null is intentional for existing configurations: the first allocation after
-- upgrading records its period without resetting an in-use counter.
ALTER TABLE numbering_configurations ADD COLUMN sequence_period VARCHAR(7);

-- The legacy allocator incremented current_sequence and then formatted one
-- more than that value. Store the last issued value under the new semantics.
-- An unused counter remains zero, so its first allocation can use sequence_start.
-- Also reconcile documents if a counter was reset/recreated. Match the literal
-- prefix/suffix (never a regex), then the old YY field for YEARLY and the numeric
-- sequence. MONTHLY formerly had no date field. Include soft-deleted documents:
-- their numbers remain reserved by the document_number unique constraint.
WITH configuration_format AS (
    SELECT id, document_type_id, padding, reset_policy,
           prefix || CASE WHEN suffix IS NULL OR suffix ~ '^\s*$' THEN '' ELSE suffix END AS literal_prefix
    FROM numbering_configurations
), matching_numbers AS (
    SELECT c.id,
           substring(d.document_number FROM char_length(c.literal_prefix) + 1) AS number_part,
           c.padding,
           CASE WHEN c.reset_policy = 'YEARLY' THEN 2 ELSE 0 END AS period_length
    FROM configuration_format c
    JOIN generated_documents d ON d.document_type_id = c.document_type_id
    WHERE left(d.document_number, char_length(c.literal_prefix)) = c.literal_prefix
), issued_sequences AS (
    SELECT id,
           max(CASE
               WHEN number_part ~ '^[0-9]+$'
                    AND char_length(number_part) >= period_length + greatest(padding, 1)
               THEN substring(number_part FROM period_length + 1)::numeric
               ELSE NULL
           END) AS last_issued
    FROM matching_numbers
    GROUP BY id
)
UPDATE numbering_configurations c
SET current_sequence = greatest(
    CASE WHEN c.current_sequence > 0 THEN c.current_sequence::numeric + 1
         ELSE c.current_sequence::numeric END,
    coalesce(i.last_issued, 0)
)::bigint
FROM (
    SELECT c.id, i.last_issued
    FROM numbering_configurations c
    LEFT JOIN issued_sequences i ON i.id = c.id
) i
WHERE c.id = i.id;

-- Numeric arithmetic above deliberately fails if the migrated high-water mark
-- exceeds BIGINT. Flyway rolls back this migration instead of wrapping a counter
-- and potentially reissuing an existing number.
