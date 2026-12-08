-- V1_225: snapshot the per-order line name (open-price items) on invoice lines so invoices keep it.
ALTER TABLE invoice_lines ADD COLUMN IF NOT EXISTS line_name VARCHAR(255);
UPDATE invoice_lines il
   SET line_name = ol.line_name
  FROM order_lines ol
 WHERE il.order_line_id = ol.id
   AND ol.line_name IS NOT NULL
   AND il.line_name IS NULL;
