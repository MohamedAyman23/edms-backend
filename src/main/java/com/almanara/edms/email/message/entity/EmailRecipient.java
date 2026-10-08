package com.almanara.edms.email.message.entity;

import com.almanara.edms.common.entity.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "email_recipients")
public class EmailRecipient extends BaseEntity {

    public enum Type {
        TO, CC, BCC
    }

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "email_id", nullable = false)
    private EmailMessage email;

    @Enumerated(EnumType.STRING)
    @Column(name = "recipient_type", nullable = false, length = 3)
    private Type type;

    @Column(name = "address", nullable = false, length = 320)
    private String address;

    @Column(name = "display_name", length = 200)
    private String displayName;

    public EmailRecipient(Type type, String address, String displayName) {
        this.type = type;
        this.address = address;
        this.displayName = displayName;
    }
}
