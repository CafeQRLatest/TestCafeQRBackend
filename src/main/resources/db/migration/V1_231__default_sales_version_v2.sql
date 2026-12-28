-- New configurations default to POS V2. Existing rows are left untouched.
ALTER TABLE system_configurations ALTER COLUMN sales_version SET DEFAULT 'v2';
ALTER TABLE system_configurations ALTER COLUMN pos_v2_enabled SET DEFAULT TRUE;
