-- V1_227: Founder Dashboard SaaS FinOps schema, classification, revenue split, and idempotent backfill

-- 1. Clients: tenant classification, internal test isolation, contract value override, churn tracking
ALTER TABLE clients
    ADD COLUMN IF NOT EXISTS account_type VARCHAR(30) NOT NULL DEFAULT 'UNPAID',
    ADD COLUMN IF NOT EXISTS is_internal_test BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS contracted_annual_value_paise BIGINT,
    ADD COLUMN IF NOT EXISTS churned_at TIMESTAMP,
    ADD COLUMN IF NOT EXISTS cancellation_reason VARCHAR(255);

CREATE INDEX IF NOT EXISTS idx_clients_account_type_test
    ON clients (account_type, is_internal_test);

-- 2. Organizations: branch-level contract override & complimentary flag
ALTER TABLE organizations
    ADD COLUMN IF NOT EXISTS contracted_annual_value_paise BIGINT,
    ADD COLUMN IF NOT EXISTS is_complimentary BOOLEAN NOT NULL DEFAULT FALSE;

-- 3. Client Subscription Modules: complimentary flag & captured annual price
ALTER TABLE client_subscription_modules
    ADD COLUMN IF NOT EXISTS is_complimentary BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS annual_price_paise BIGINT;

-- 4. Subscription Payments: recurring vs one-time revenue split, service periods, invoice due date, hardware link
ALTER TABLE subscription_payments
    ADD COLUMN IF NOT EXISTS revenue_type VARCHAR(30) NOT NULL DEFAULT 'SUBSCRIPTION',
    ADD COLUMN IF NOT EXISTS recurring_amount_paise BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS one_time_amount_paise BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS period_start TIMESTAMP,
    ADD COLUMN IF NOT EXISTS period_end TIMESTAMP,
    ADD COLUMN IF NOT EXISTS due_date TIMESTAMP,
    ADD COLUMN IF NOT EXISTS source_hardware_order_id UUID;

CREATE UNIQUE INDEX IF NOT EXISTS uq_sub_payments_hardware_order_id
    ON subscription_payments (source_hardware_order_id)
    WHERE source_hardware_order_id IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_sub_payments_status_created
    ON subscription_payments (status, created_at DESC);

-- 5. Hardware Orders: recurring vs one-time split
ALTER TABLE hardware_orders
    ADD COLUMN IF NOT EXISTS recurring_amount_paise BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS one_time_amount_paise BIGINT NOT NULL DEFAULT 0;

-- 6. Subscription Events: MRR movement ledger (NEW_PAID, EXPANSION, CONTRACTION, CHURN, REACTIVATION, RENEWAL)
CREATE TABLE IF NOT EXISTS subscription_events (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    client_id UUID NOT NULL,
    org_id UUID,
    event_type VARCHAR(40) NOT NULL,
    previous_mrr_paise BIGINT NOT NULL DEFAULT 0,
    new_mrr_paise BIGINT NOT NULL DEFAULT 0,
    mrr_delta_paise BIGINT NOT NULL DEFAULT 0,
    currency VARCHAR(10) NOT NULL DEFAULT 'INR',
    payment_id UUID,
    notes TEXT,
    effective_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_sub_event_client FOREIGN KEY (client_id) REFERENCES clients (id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_sub_events_client_effective
    ON subscription_events (client_id, effective_at);

CREATE INDEX IF NOT EXISTS idx_sub_events_type_effective
    ON subscription_events (event_type, effective_at);

CREATE INDEX IF NOT EXISTS idx_sub_events_payment_id
    ON subscription_events (payment_id)
    WHERE payment_id IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_expenses_client_active_date
    ON expenses (client_id, isactive, expense_date);

-- ============================================================================
-- Idempotent Backfills
-- ============================================================================

-- (a) Flag company own POS store (cafeqrllp@gmail.com) as COMPANY_LEDGER & internal test
UPDATE clients
SET account_type = 'COMPANY_LEDGER',
    is_internal_test = TRUE
WHERE LOWER(TRIM(COALESCE(email, ''))) = 'cafeqrllp@gmail.com'
   OR id IN (
       SELECT DISTINCT u.client_id
       FROM users u
       WHERE u.client_id IS NOT NULL
         AND LOWER(TRIM(COALESCE(u.email, ''))) = 'cafeqrllp@gmail.com'
   );

-- (b) Flag dummy/test tenants
UPDATE clients
SET is_internal_test = TRUE
WHERE is_internal_test = FALSE
  AND (
      LOWER(COALESCE(name, '')) LIKE '%dummy%'
      OR LOWER(COALESCE(name, '')) LIKE '%test cafe%'
      OR LOWER(COALESCE(email, '')) LIKE '%@test%'
      OR EXISTS (
          SELECT 1
          FROM organizations o
          WHERE o.client_id = clients.id
            AND (
                LOWER(COALESCE(o.name, '')) LIKE '%dummy%'
                OR LOWER(COALESCE(o.name, '')) LIKE '%test cafe%'
            )
      )
  );

-- (c1) Backfill hardware_orders recurring vs one-time breakdown (1yr software: USD=1200, INR=99900 capped at amount_paise)
UPDATE hardware_orders
SET recurring_amount_paise = CASE
        WHEN UPPER(COALESCE(currency, 'INR')) = 'USD' THEN LEAST(GREATEST(amount_paise, 0), 1200)
        ELSE LEAST(GREATEST(amount_paise, 0), 99900)
    END,
    one_time_amount_paise = GREATEST(
        amount_paise - (
            CASE
                WHEN UPPER(COALESCE(currency, 'INR')) = 'USD' THEN LEAST(GREATEST(amount_paise, 0), 1200)
                ELSE LEAST(GREATEST(amount_paise, 0), 99900)
            END
        ),
        0
    )
WHERE recurring_amount_paise = 0
  AND one_time_amount_paise = 0
  AND amount_paise > 0;

-- (c2) Link any existing subscription_payments matching a PAID hardware_order payment_id
UPDATE subscription_payments sp
SET source_hardware_order_id = ho.id,
    revenue_type = CASE
        WHEN UPPER(COALESCE(ho.plan_id, '')) = 'SOFTWARE_ONLY' THEN 'SUBSCRIPTION'
        ELSE 'HARDWARE_BUNDLE'
    END,
    recurring_amount_paise = ho.recurring_amount_paise,
    one_time_amount_paise = ho.one_time_amount_paise
FROM hardware_orders ho
WHERE UPPER(COALESCE(ho.status, '')) = 'PAID'
  AND ho.razorpay_payment_id IS NOT NULL
  AND TRIM(ho.razorpay_payment_id) <> ''
  AND sp.payment_id = TRIM(ho.razorpay_payment_id)
  AND sp.source_hardware_order_id IS NULL
  AND NOT EXISTS (
      SELECT 1 FROM subscription_payments sp2 WHERE sp2.source_hardware_order_id = ho.id
  );

-- (c3) Insert PAID hardware_orders into subscription_payments matched by provisioned_client_id or email in users/clients
INSERT INTO subscription_payments (
    id,
    client_id,
    org_id,
    payment_id,
    order_id,
    amount,
    currency,
    payment_method,
    description,
    billing_cycle,
    status,
    revenue_type,
    recurring_amount_paise,
    one_time_amount_paise,
    period_start,
    period_end,
    source_hardware_order_id,
    created_at
)
SELECT
    gen_random_uuid(),
    rc.client_id,
    ro.org_id,
    COALESCE(NULLIF(TRIM(ho.razorpay_payment_id), ''), 'HWO-PAY-' || ho.id::text),
    COALESCE(NULLIF(TRIM(ho.razorpay_order_id), ''), 'HWO-ORD-' || ho.id::text),
    ho.amount_paise,
    LEFT(UPPER(COALESCE(NULLIF(TRIM(ho.currency), ''), 'INR')), 10),
    'RAZORPAY',
    LEFT(COALESCE(NULLIF(TRIM(ho.plan_name), ''), ho.plan_id, 'Hardware Bundle Order'), 255),
    'ANNUAL',
    'PAID',
    CASE
        WHEN UPPER(COALESCE(ho.plan_id, '')) = 'SOFTWARE_ONLY' THEN 'SUBSCRIPTION'
        ELSE 'HARDWARE_BUNDLE'
    END,
    ho.recurring_amount_paise,
    ho.one_time_amount_paise,
    COALESCE(ho.provisioned_at, ho.created_at, CURRENT_TIMESTAMP),
    COALESCE(ho.provisioned_at, ho.created_at, CURRENT_TIMESTAMP) + INTERVAL '1 year',
    ho.id,
    COALESCE(ho.created_at, CURRENT_TIMESTAMP)
FROM hardware_orders ho
CROSS JOIN LATERAL (
    SELECT COALESCE(
        (SELECT c.id FROM clients c WHERE c.id = ho.provisioned_client_id LIMIT 1),
        (SELECT u.client_id
         FROM users u
         JOIN clients c ON c.id = u.client_id
         WHERE ho.customer_email IS NOT NULL
           AND TRIM(ho.customer_email) <> ''
           AND LOWER(TRIM(u.email)) = LOWER(TRIM(ho.customer_email))
         ORDER BY u.created_at ASC
         LIMIT 1),
        (SELECT c.id
         FROM clients c
         WHERE ho.customer_email IS NOT NULL
           AND TRIM(ho.customer_email) <> ''
           AND LOWER(TRIM(c.email)) = LOWER(TRIM(ho.customer_email))
         ORDER BY c.created_at ASC
         LIMIT 1)
    ) AS client_id
) rc
CROSS JOIN LATERAL (
    SELECT COALESCE(
        (SELECT u.org_id
         FROM users u
         WHERE u.client_id = rc.client_id
           AND u.org_id IS NOT NULL
           AND ho.customer_email IS NOT NULL
           AND TRIM(ho.customer_email) <> ''
           AND LOWER(TRIM(u.email)) = LOWER(TRIM(ho.customer_email))
         ORDER BY u.created_at ASC
         LIMIT 1),
        (SELECT o.id
         FROM organizations o
         WHERE o.client_id = rc.client_id
         ORDER BY CASE WHEN UPPER(COALESCE(o.branch_code, '')) = 'HQ' THEN 0 ELSE 1 END, o.created_at ASC
         LIMIT 1)
    ) AS org_id
) ro
WHERE UPPER(COALESCE(ho.status, '')) = 'PAID'
  AND rc.client_id IS NOT NULL
  AND NOT EXISTS (
      SELECT 1
      FROM subscription_payments sp
      WHERE sp.source_hardware_order_id = ho.id
         OR (
             ho.razorpay_payment_id IS NOT NULL
             AND TRIM(ho.razorpay_payment_id) <> ''
             AND sp.payment_id = TRIM(ho.razorpay_payment_id)
         )
  )
ON CONFLICT DO NOTHING;

-- (d) Backfill existing subscription_payments periods, status, and recurring vs one-time split
UPDATE subscription_payments
SET status = 'PAID'
WHERE status IS NULL;

UPDATE subscription_payments
SET period_start = COALESCE(period_start, created_at),
    period_end = COALESCE(period_end, COALESCE(period_start, created_at) + INTERVAL '1 year')
WHERE period_start IS NULL
   OR period_end IS NULL;

UPDATE subscription_payments
SET one_time_amount_paise = CASE
        WHEN UPPER(COALESCE(revenue_type, '')) = 'SETUP_FEE'
            THEN GREATEST(amount, 0)
        WHEN LOWER(COALESCE(description, '')) LIKE '%setup%'
          OR COALESCE(description, '') LIKE '%1499%'
          OR UPPER(COALESCE(description, '')) LIKE '%SETUP_FEE%'
            THEN LEAST(GREATEST(amount, 0), 149900)
        ELSE 0
    END,
    recurring_amount_paise = CASE
        WHEN UPPER(COALESCE(revenue_type, '')) = 'SETUP_FEE'
            THEN 0
        WHEN LOWER(COALESCE(description, '')) LIKE '%setup%'
          OR COALESCE(description, '') LIKE '%1499%'
          OR UPPER(COALESCE(description, '')) LIKE '%SETUP_FEE%'
            THEN GREATEST(amount - LEAST(GREATEST(amount, 0), 149900), 0)
        ELSE GREATEST(amount, 0)
    END,
    revenue_type = CASE
        WHEN UPPER(COALESCE(revenue_type, '')) = 'SETUP_FEE'
            THEN 'SETUP_FEE'
        WHEN (LOWER(COALESCE(description, '')) LIKE '%setup%'
           OR COALESCE(description, '') LIKE '%1499%'
           OR UPPER(COALESCE(description, '')) LIKE '%SETUP_FEE%')
          AND GREATEST(amount - LEAST(GREATEST(amount, 0), 149900), 0) = 0
            THEN 'SETUP_FEE'
        ELSE COALESCE(NULLIF(TRIM(revenue_type), ''), 'SUBSCRIPTION')
    END
WHERE source_hardware_order_id IS NULL
  AND recurring_amount_paise = 0
  AND one_time_amount_paise = 0
  AND amount > 0;

-- (e) Classify clients.account_type (skipping COMPANY_LEDGER and PARTNER)
UPDATE clients c
SET account_type = CASE
    WHEN EXISTS (
        SELECT 1
        FROM subscription_payments sp
        WHERE sp.client_id = c.id
          AND (sp.status IS NULL OR UPPER(sp.status) = 'PAID')
          AND sp.amount > 0
    ) OR EXISTS (
        SELECT 1
        FROM hardware_orders ho
        WHERE UPPER(COALESCE(ho.status, '')) = 'PAID'
          AND ho.amount_paise > 0
          AND (
              ho.provisioned_client_id = c.id
              OR (
                  ho.customer_email IS NOT NULL
                  AND TRIM(ho.customer_email) <> ''
                  AND (
                      LOWER(TRIM(ho.customer_email)) = LOWER(TRIM(COALESCE(c.email, '')))
                      OR EXISTS (
                          SELECT 1
                          FROM users u
                          WHERE u.client_id = c.id
                            AND LOWER(TRIM(u.email)) = LOWER(TRIM(ho.customer_email))
                      )
                  )
              )
          )
    ) THEN 'PAID'
    WHEN UPPER(COALESCE(c.subscription_status, '')) = 'TRIAL'
     AND (
         c.subscription_expiry_date > CURRENT_TIMESTAMP
         OR EXISTS (
             SELECT 1
             FROM organizations o
             WHERE o.client_id = c.id
               AND UPPER(COALESCE(o.subscription_status, '')) = 'TRIAL'
               AND o.subscription_expiry_date > CURRENT_TIMESTAMP
         )
     ) THEN 'TRIAL'
    WHEN (
        UPPER(COALESCE(c.subscription_status, '')) = 'ACTIVE'
        AND c.subscription_expiry_date > CURRENT_TIMESTAMP
    ) OR EXISTS (
        SELECT 1
        FROM organizations o
        WHERE o.client_id = c.id
          AND UPPER(COALESCE(o.subscription_status, '')) = 'ACTIVE'
          AND o.subscription_expiry_date > CURRENT_TIMESTAMP
    ) THEN 'COMPLIMENTARY'
    ELSE 'UNPAID'
END
WHERE UPPER(COALESCE(c.account_type, 'UNPAID')) NOT IN ('COMPANY_LEDGER', 'PARTNER');

-- Sync complimentary flags on active branches/modules of COMPLIMENTARY clients
UPDATE organizations o
SET is_complimentary = TRUE
FROM clients c
WHERE o.client_id = c.id
  AND c.account_type = 'COMPLIMENTARY'
  AND o.is_complimentary = FALSE
  AND UPPER(COALESCE(o.subscription_status, '')) = 'ACTIVE'
  AND o.subscription_expiry_date > CURRENT_TIMESTAMP;

UPDATE client_subscription_modules m
SET is_complimentary = TRUE
FROM clients c
WHERE m.client_id = c.id
  AND c.account_type = 'COMPLIMENTARY'
  AND m.is_complimentary = FALSE
  AND UPPER(COALESCE(m.status, '')) = 'ACTIVE'
  AND (m.expiry_date IS NULL OR m.expiry_date > CURRENT_TIMESTAMP);

-- (f) Seed baseline NEW_PAID / RENEWAL events into subscription_events idempotently
WITH ordered_paid AS (
    SELECT
        sp.id AS payment_id,
        sp.client_id,
        sp.org_id,
        ROUND(sp.recurring_amount_paise / 12.0)::BIGINT AS mrr_paise,
        UPPER(COALESCE(NULLIF(TRIM(sp.currency), ''), 'INR')) AS currency,
        sp.description,
        sp.payment_id AS gateway_payment_id,
        COALESCE(sp.period_start, sp.created_at, CURRENT_TIMESTAMP) AS effective_at,
        COALESCE(sp.created_at, CURRENT_TIMESTAMP) AS created_at,
        ROW_NUMBER() OVER (
            PARTITION BY sp.client_id
            ORDER BY COALESCE(sp.period_start, sp.created_at, CURRENT_TIMESTAMP) ASC, sp.created_at ASC, sp.id ASC
        ) AS rn
    FROM subscription_payments sp
    JOIN clients c ON c.id = sp.client_id
    WHERE UPPER(COALESCE(sp.status, 'PAID')) = 'PAID'
      AND sp.recurring_amount_paise > 0
      AND UPPER(COALESCE(c.account_type, 'UNPAID')) <> 'COMPANY_LEDGER'
),
events_with_prev AS (
    SELECT
        op.*,
        CASE
            WHEN op.rn = 1 THEN 0::BIGINT
            ELSE COALESCE(
                LAG(op.mrr_paise) OVER (
                    PARTITION BY op.client_id
                    ORDER BY op.rn ASC
                ),
                0::BIGINT
            )
        END AS previous_mrr_paise
    FROM ordered_paid op
)
INSERT INTO subscription_events (
    id,
    client_id,
    org_id,
    event_type,
    previous_mrr_paise,
    new_mrr_paise,
    mrr_delta_paise,
    currency,
    payment_id,
    notes,
    effective_at,
    created_at
)
SELECT
    gen_random_uuid(),
    e.client_id,
    e.org_id,
    CASE WHEN e.rn = 1 THEN 'NEW_PAID' ELSE 'RENEWAL' END,
    e.previous_mrr_paise,
    e.mrr_paise,
    (e.mrr_paise - e.previous_mrr_paise),
    LEFT(e.currency, 10),
    e.payment_id,
    LEFT('Backfilled from payment ' || e.gateway_payment_id || COALESCE(' (' || NULLIF(TRIM(e.description), '') || ')', ''), 1000),
    e.effective_at,
    e.created_at
FROM events_with_prev e
WHERE NOT EXISTS (
    SELECT 1 FROM subscription_events se WHERE se.payment_id = e.payment_id
);
