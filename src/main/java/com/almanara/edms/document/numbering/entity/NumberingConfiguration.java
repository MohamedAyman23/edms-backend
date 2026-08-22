package com.almanara.edms.document.numbering.entity;

import com.almanara.edms.common.entity.BaseEntity;
import com.almanara.edms.document.type.entity.DocumentType;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "numbering_configurations")
public class NumberingConfiguration extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "document_type_id", nullable = false, unique = true)
    private DocumentType documentType;

    @Column(name = "prefix", nullable = false, length = 10)
    private String prefix;

    @Column(name = "suffix", length = 10)
    private String suffix;

    @Column(name = "sequence_start", nullable = false)
    private Long sequenceStart = 1L;

    @Column(name = "current_sequence", nullable = false)
    private Long currentSequence = 0L;

    @Column(name = "padding", nullable = false)
    private Integer padding = 6;

    @Column(name = "reset_policy", nullable = false, length = 20)
    @Enumerated(EnumType.STRING)
    private ResetPolicy resetPolicy = ResetPolicy.NEVER;

    public enum ResetPolicy {
        NEVER,
        YEARLY,
        MONTHLY
    }

    public String generateNumber(Integer year) {
        String seqStr = String.format("%0" + padding + "d", currentSequence + 1);
        String result = prefix;
        if (suffix != null && !suffix.isBlank()) {
            result += suffix;
        }
        if (resetPolicy == ResetPolicy.YEARLY && year != null) {
            result += String.format("%02d", year % 100);
        }
        result += seqStr;
        return result;
    }
}