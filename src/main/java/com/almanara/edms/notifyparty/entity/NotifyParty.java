package com.almanara.edms.notifyparty.entity;

import com.almanara.edms.common.entity.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Entity representing a notify party.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "notify_parties")
public class NotifyParty extends BaseEntity {

    /**
     * Name of the notify party (unique).
     */
    @Column(name = "notify_party_name", nullable = false, length = 200)
    private String notifyPartyName;

    /**
     * Address of the notify party.
     */
    @Column(name = "address", length = 500)
    private String address;

    /**
     * Country of the notify party.
     */
    @Column(name = "country", length = 100)
    private String country;

    /**
     * Contact details (phone, email, etc.).
     */
    @Column(name = "contact_details", length = 300)
    private String contactDetails;
}