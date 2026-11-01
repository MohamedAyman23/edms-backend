package com.almanara.edms.shipment.entity;

import com.almanara.edms.common.entity.BaseEntity;
import com.almanara.edms.consignee.entity.Consignee;
import com.almanara.edms.customer.entity.Customer;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.generated.entity.RuntimeValuesConverter;
import com.almanara.edms.freightforwarder.entity.FreightForwarder;
import com.almanara.edms.incoterm.entity.Incoterm;
import com.almanara.edms.notifyparty.entity.NotifyParty;
import com.almanara.edms.port.entity.Port;
import com.almanara.edms.shipment.enums.ShipmentStatus;
import com.almanara.edms.shippingline.entity.ShippingLine;
import com.almanara.edms.shippingterm.entity.ShippingTerm;

import org.hibernate.annotations.BatchSize;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Entity representing a shipment.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "shipments")
public class Shipment extends BaseEntity {

    /**
     * Unique shipment identifier (business number).
     */
    @Column(name = "shipment_number", nullable = false, unique = true, length = 50)
    private String shipmentNumber;

    /**
     * The customer for this shipment.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "customer_id", nullable = false)
    private Customer customer;

    /**
     * The consignee for this shipment.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "consignee_id")
    private Consignee consignee;

    /**
     * The notify party for this shipment.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "notify_party_id")
    private NotifyParty notifyParty;

    /**
     * Port of loading.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "port_of_loading_id")
    private Port portOfLoading;

    /**
     * Port of discharge.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "port_of_discharge_id")
    private Port portOfDischarge;

    /**
     * Place of delivery (free text).
     */
    @Column(name = "place_of_delivery", length = 200)
    private String placeOfDelivery;

    /**
     * Incoterm applicable.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "incoterm_id")
    private Incoterm incoterm;

    /**
     * Shipping term.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "shipping_term_id")
    private ShippingTerm shippingTerm;

    /**
     * Shipping line.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "shipping_line_id")
    private ShippingLine shippingLine;

    /**
     * Freight forwarder.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "freight_forwarder_id")
    private FreightForwarder freightForwarder;

    /**
     * Vessel name.
     */
    @Column(name = "vessel", length = 100)
    private String vessel;

    /**
     * Voyage number.
     */
    @Column(name = "voyage", length = 50)
    private String voyage;

    /**
     * Bill of Lading number, issued by the carrier (usually after departure).
     */
    @Column(name = "bl_number", length = 100)
    private String blNumber;

    /**
     * Carrier booking reference, known at booking time.
     */
    @Column(name = "booking_reference", length = 100)
    private String bookingReference;

    /**
     * Shipping date.
     */
    @Column(name = "shipping_date")
    private Instant shippingDate;

    /**
     * Estimated arrival date.
     */
    @Column(name = "arrival_date")
    private Instant arrivalDate;

    /**
     * Current status of the shipment.
     */
    @Column(name = "status", nullable = false, length = 20)
    @Enumerated(EnumType.STRING)
    private ShipmentStatus status = ShipmentStatus.PLANNED;

    /**
     * Additional notes.
     */
    @Column(name = "notes", columnDefinition = "TEXT")
    private String notes;

    /**
     * Custom values (spec 011 CV): string key/value pairs that seed the runtime values of the documents generated
     * for this shipment. Changed only through the custom-values endpoint, never through the shipment DTOs. A NULL
     * column reads back as an immutable empty map, so callers copy before changing.
     */
    @Convert(converter = RuntimeValuesConverter.class)
    @Column(name = "custom_values", columnDefinition = "TEXT")
    private Map<String, String> customValues = new HashMap<>();

    /**
     * List of containers in this shipment.
     */
    @OneToMany(mappedBy = "shipment", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    @BatchSize(size = 20)
    private List<Container> containers = new ArrayList<>();

    /**
     * Generated documents linked to this shipment, derived from {@code generated_documents.shipment_id} (the
     * authoritative link, spec 009 FR-013). Read-only here: links change only through the document's own
     * {@code shipment} (see ShipmentDocumentLink). The legacy {@code shipment_documents} table is not mapped.
     */
    @OneToMany(mappedBy = "shipment", fetch = FetchType.LAZY)
    @BatchSize(size = 20)
    private Set<GeneratedDocument> documents = new HashSet<>();

    /**
     * Government files uploaded for this shipment. Read-only here, without cascade or orphan removal: a file is
     * written and removed only through GovernmentFileService, which also removes them all, with durable cleanup of
     * their objects, when the shipment is permanently purged (ShipmentService.purge).
     */
    @OneToMany(mappedBy = "shipment", fetch = FetchType.LAZY)
    @BatchSize(size = 20)
    private List<GovernmentFile> governmentFiles = new ArrayList<>();
}