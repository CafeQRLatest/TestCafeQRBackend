-- V1_234: bill merge - several orders paid with one payment, each keeping its own invoice and payment rows
CREATE TABLE IF NOT EXISTS bill_groups (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    client_id UUID,
    org_id UUID,
    bill_no VARCHAR(40) NOT NULL,
    tender_references TEXT,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(255),
    updated_by VARCHAR(255)
);

ALTER TABLE orders ADD COLUMN IF NOT EXISTS bill_group_id UUID REFERENCES bill_groups(id);
CREATE INDEX IF NOT EXISTS idx_orders_bill_group ON orders(bill_group_id) WHERE bill_group_id IS NOT NULL;

ALTER TABLE system_configurations ADD COLUMN IF NOT EXISTS bill_merge_enabled BOOLEAN NOT NULL DEFAULT FALSE;
