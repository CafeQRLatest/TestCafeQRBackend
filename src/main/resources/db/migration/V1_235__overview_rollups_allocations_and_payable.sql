-- The Overview now totals the payable amount (with round-off) and reads payments through their
-- allocations. Refresh a day when an allocation changes, and drop the days computed with the old rules
-- so the rollup job rebuilds them (until then the Overview reads live data).
DROP TRIGGER IF EXISTS trg_payment_allocations_stats_dirty ON payment_allocations;
CREATE TRIGGER trg_payment_allocations_stats_dirty AFTER INSERT OR UPDATE OR DELETE ON payment_allocations
    FOR EACH ROW EXECUTE FUNCTION trg_order_child_stats_dirty();

CREATE INDEX IF NOT EXISTS idx_payment_allocations_order_id ON payment_allocations (order_id);
CREATE INDEX IF NOT EXISTS idx_payment_allocations_payment_id ON payment_allocations (payment_id);

DELETE FROM order_stats_daily;
DELETE FROM order_stats_day;
