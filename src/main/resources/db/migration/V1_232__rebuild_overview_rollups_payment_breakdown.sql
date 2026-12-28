-- The Overview payment breakdown now follows the Payment Breakdown report (actual amounts paid,
-- all active payments, CREDIT/UNASSIGNED fallback). Drop the old pre-aggregated days so the rollup
-- job rebuilds them with the new rules; until then the Overview reads live data.
DELETE FROM order_stats_daily;
DELETE FROM order_stats_day;
