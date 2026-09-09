-- ===============================================================
-- Flyway Migration: V4__create_orders.sql
-- Description: Create orders table & orderItems table &
-- ===============================================================

CREATE TABLE orders (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    created_by VARCHAR(100),
    updated_by VARCHAR(100),
    version BIGINT NOT NULL DEFAULT 0,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    user_status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',

    order_number VARCHAR(50) NOT NULL,
    customer_id UUID NOT NULL,

    order_type VARCHAR(20) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'DRAFT',

    currency VARCHAR(10),

    subtotal NUMERIC(19,4) DEFAULT 0,
    discount_amount NUMERIC(19,4) DEFAULT 0,
    tax_amount NUMERIC(19,4) DEFAULT 0,
    total_amount NUMERIC(19,4) DEFAULT 0,

    notes VARCHAR(2000),

    ordered_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,
    cancelled_at TIMESTAMPTZ,

    CONSTRAINT uk_orders_order_number
        UNIQUE (order_number),

    CONSTRAINT fk_orders_customer
        FOREIGN KEY (customer_id)
        REFERENCES customers(id)
);

CREATE TABLE order_items (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    created_by VARCHAR(100),
    updated_by VARCHAR(100),
    version BIGINT NOT NULL DEFAULT 0,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    user_status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',

    order_id UUID NOT NULL,
    product_id UUID,

    product_code VARCHAR(50),
    product_name VARCHAR(200) NOT NULL,
    unit_of_measure VARCHAR(20) NOT NULL,

    quantity NUMERIC(19,4) NOT NULL,
    unit_price NUMERIC(19,4) NOT NULL,

    discount_amount NUMERIC(19,4) DEFAULT 0,
    tax_amount NUMERIC(19,4) DEFAULT 0,
    total_amount NUMERIC(19,4) NOT NULL,

    notes VARCHAR(1000),

    CONSTRAINT fk_order_items_order
        FOREIGN KEY (order_id)
        REFERENCES orders(id)
        ON DELETE CASCADE,

    CONSTRAINT fk_order_items_product
        FOREIGN KEY (product_id)
        REFERENCES products(id)
);

CREATE INDEX idx_orders_customer_id ON orders(customer_id);
CREATE INDEX idx_orders_status ON orders(status);
CREATE INDEX idx_orders_order_type ON orders(order_type);
CREATE INDEX idx_orders_created_at ON orders(created_at);

CREATE INDEX idx_order_items_order_id ON order_items(order_id);
CREATE INDEX idx_order_items_product_id ON order_items(product_id);