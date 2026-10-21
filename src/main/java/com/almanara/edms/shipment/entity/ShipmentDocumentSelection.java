package com.almanara.edms.shipment.entity;

import com.almanara.edms.common.entity.BaseEntity;
import com.almanara.edms.document.type.entity.DocumentType;

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * One document type in a shipment's saved selection for bulk generation (spec 011 SEL). Rows are replaced as a whole
 * and physically deleted, never soft-deleted, so the inherited {@code active} flag stays true.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "shipment_document_selections", uniqueConstraints = @UniqueConstraint(
        name = "uk_shipment_document_selections_pair", columnNames = { "shipment_id", "document_type_id" }))
public class ShipmentDocumentSelection extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "shipment_id", nullable = false)
    private Shipment shipment;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "document_type_id", nullable = false)
    private DocumentType documentType;
}
