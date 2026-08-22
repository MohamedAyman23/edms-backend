package com.almanara.edms.document.selection.entity;

import com.almanara.edms.common.entity.BaseEntity;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.util.List;
import java.util.UUID;

@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "document_selections")
public class DocumentSelection extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "generated_document_id", nullable = false)
    private GeneratedDocument generatedDocument;

    @Column(name = "table_name", nullable = false, length = 100)
    private String tableName;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "row_ids", columnDefinition = "jsonb", nullable = false)
    private List<UUID> rowIds;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "field_names", columnDefinition = "jsonb", nullable = false)
    private List<String> fieldNames;
}