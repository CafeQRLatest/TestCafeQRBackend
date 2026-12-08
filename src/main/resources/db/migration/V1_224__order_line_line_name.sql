-- V1_224: per-order-line custom display name (open-price items).
-- Printed on KOT / bill / PDF in place of the product name when the print template allows it.
ALTER TABLE order_lines ADD COLUMN IF NOT EXISTS line_name VARCHAR(255);
