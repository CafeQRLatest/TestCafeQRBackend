ALTER TABLE products ADD COLUMN hidden_channels TEXT;
UPDATE products SET hidden_channels = 'DELIVERY' WHERE is_delivery_visible = false;
