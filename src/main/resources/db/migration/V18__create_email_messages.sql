-- ============================================================
-- V18__create_email_messages.sql
--
-- The email module's business/audit record: one email_messages row
-- per sent email (QUEUED -> PROCESSING -> SENT | FAILED), its
-- recipients, and a metadata snapshot of each attached document.
-- File bytes are never stored here: the worker reads them from
-- storage at send time and records their SHA-256.
--
-- No tenant_id yet: every lookup goes through the email id or its
-- creator, so a tenant column and filter can be added later.
-- ============================================================

CREATE TABLE email_messages (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    sender_mailbox VARCHAR(320) NOT NULL,
    subject VARCHAR(255) NOT NULL,
    body_html TEXT NOT NULL,
    body_text TEXT NOT NULL,

    status VARCHAR(20) NOT NULL DEFAULT 'QUEUED'
        CHECK (status IN ('QUEUED', 'PROCESSING', 'SENT', 'FAILED')),
    attempts INTEGER NOT NULL DEFAULT 0,
    provider VARCHAR(30),
    provider_message_id VARCHAR(255),
    last_error VARCHAR(1000),

    queued_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    processing_started_at TIMESTAMPTZ,
    sent_at TIMESTAMPTZ,
    failed_at TIMESTAMPTZ,

    -- optional business context; the email (an audit record) outlives a purged shipment or customer
    shipment_id UUID REFERENCES shipments(id) ON DELETE SET NULL,
    customer_id UUID REFERENCES customers(id) ON DELETE SET NULL,

    -- Standard audit
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    user_status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by VARCHAR(100),
    updated_by VARCHAR(100)
);

CREATE INDEX idx_email_messages_created_by ON email_messages (created_by, created_at DESC);
CREATE INDEX idx_email_messages_status ON email_messages (status);
-- the stale-PROCESSING recovery scan
CREATE INDEX idx_email_messages_processing ON email_messages (processing_started_at) WHERE status = 'PROCESSING';
CREATE INDEX idx_email_messages_shipment ON email_messages (shipment_id) WHERE shipment_id IS NOT NULL;
CREATE INDEX idx_email_messages_customer ON email_messages (customer_id) WHERE customer_id IS NOT NULL;

CREATE TABLE email_recipients (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    email_id UUID NOT NULL REFERENCES email_messages(id) ON DELETE CASCADE,
    recipient_type VARCHAR(3) NOT NULL CHECK (recipient_type IN ('TO', 'CC', 'BCC')),
    address VARCHAR(320) NOT NULL,
    display_name VARCHAR(200),

    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    user_status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by VARCHAR(100),
    updated_by VARCHAR(100)
);

CREATE INDEX idx_email_recipients_email ON email_recipients (email_id);

CREATE TABLE email_attachments (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    email_id UUID NOT NULL REFERENCES email_messages(id) ON DELETE CASCADE,
    source_type VARCHAR(20) NOT NULL CHECK (source_type IN ('DOCUMENT')),

    -- snapshot of the generated document when the email was queued; the snapshot columns keep the details
    -- when the document is purged later (document_id then becomes NULL)
    document_id UUID REFERENCES generated_documents(id) ON DELETE SET NULL,
    document_version VARCHAR(20),
    storage_key VARCHAR(500) NOT NULL,
    file_name VARCHAR(255) NOT NULL,
    mime_type VARCHAR(100),
    size_bytes BIGINT NOT NULL,
    -- hash of the exact bytes sent, recorded by the worker
    sha256 VARCHAR(64),

    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    user_status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by VARCHAR(100),
    updated_by VARCHAR(100)
);

CREATE INDEX idx_email_attachments_email ON email_attachments (email_id);
CREATE INDEX idx_email_attachments_document ON email_attachments (document_id) WHERE document_id IS NOT NULL;

-- Email history and retry permissions (EMAIL_SEND exists since V3)
INSERT INTO permissions (id, name, description) VALUES
    (gen_random_uuid(), 'EMAIL_READ_OWN', 'Can view the history of emails they sent'),
    (gen_random_uuid(), 'EMAIL_READ_ALL', 'Can view the history of all sent emails'),
    (gen_random_uuid(), 'EMAIL_RETRY', 'Can retry a failed email')
ON CONFLICT (name) DO NOTHING;

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id
FROM roles r, permissions p
WHERE r.name = 'ADMINISTRATOR'
    AND p.name IN ('EMAIL_READ_OWN', 'EMAIL_READ_ALL', 'EMAIL_RETRY')
    AND NOT EXISTS (SELECT 1 FROM role_permissions rp
                    WHERE rp.role_id = r.id AND rp.permission_id = p.id);
