-- V1_230: Exact purchase bill totals and 4-decimal unit_price scale
-- 1. Widen unit_price on order_lines and invoice_lines so ex-tax prices back-calculated from
--    tax-inclusive rates (e.g. 23.62 / 1.05 = 22.4952) do not lose precision before multiplying by qty.
-- 2. Store supplier bill round-off on orders (separate from POS sales payment round_off_amount @Formula).

ALTER TABLE order_lines ALTER COLUMN unit_price TYPE NUMERIC(15, 4);
ALTER TABLE invoice_lines ALTER COLUMN unit_price TYPE NUMERIC(15, 4);

ALTER TABLE orders ADD COLUMN IF NOT EXISTS bill_round_off NUMERIC(15, 2) DEFAULT 0;
