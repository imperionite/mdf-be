-- MDF PostgreSQL Schema
-- Flyway migration V1
-- Target: Supabase PostgreSQL
--
-- The mdf_api role must already exist.
-- The Ktor API must set app.current_user_id inside each
-- user-scoped transaction using the verified Supabase JWT subject.
--
-- Do not use a user ID supplied by the Android request body.

-- ============================================================
-- Private helper schema
-- ============================================================

CREATE SCHEMA IF NOT EXISTS private;

REVOKE ALL ON SCHEMA private FROM PUBLIC;
GRANT USAGE ON SCHEMA private TO mdf_api;

CREATE OR REPLACE FUNCTION private.current_user_id()
RETURNS UUID
LANGUAGE SQL
STABLE
SET search_path = ''
AS $$
    SELECT NULLIF(current_setting('app.current_user_id', true), '')::UUID;
$$;

REVOKE ALL ON FUNCTION private.current_user_id() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION private.current_user_id() TO mdf_api;


-- ============================================================
-- Profiles
-- ============================================================

CREATE TABLE IF NOT EXISTS public.profiles (
    id UUID PRIMARY KEY REFERENCES auth.users(id) ON DELETE CASCADE,
    display_name TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE OR REPLACE FUNCTION public.handle_new_auth_user()
RETURNS TRIGGER
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $$
BEGIN
    INSERT INTO public.profiles (id, display_name)
    VALUES (
        NEW.id,
        NULLIF(NEW.raw_user_meta_data ->> 'display_name', '')
    )
    ON CONFLICT (id) DO NOTHING;

    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS on_auth_user_created ON auth.users;

CREATE TRIGGER on_auth_user_created
AFTER INSERT ON auth.users
FOR EACH ROW
EXECUTE FUNCTION public.handle_new_auth_user();


CREATE OR REPLACE FUNCTION public.set_updated_at()
RETURNS TRIGGER
LANGUAGE plpgsql
SET search_path = ''
AS $$
BEGIN
    NEW.updated_at := NOW();
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS profiles_set_updated_at ON public.profiles;

CREATE TRIGGER profiles_set_updated_at
BEFORE UPDATE ON public.profiles
FOR EACH ROW
EXECUTE FUNCTION public.set_updated_at();


-- ============================================================
-- Prescriptions
-- ============================================================

CREATE TABLE IF NOT EXISTS public.prescriptions (
    id UUID PRIMARY KEY,
    owner_id UUID NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    physician_name TEXT NOT NULL
        CHECK (length(trim(physician_name)) > 0),
    prescription_date DATE NOT NULL,
    notes TEXT NOT NULL DEFAULT '',
    attachment_path TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    deleted_at TIMESTAMPTZ,
    revision BIGINT NOT NULL DEFAULT 1 CHECK (revision > 0),

    CHECK (
        attachment_path IS NULL
        OR left(attachment_path, length(owner_id::TEXT) + 1)
            = owner_id::TEXT || '/'
    ),

    UNIQUE (id, owner_id)
);

CREATE INDEX IF NOT EXISTS idx_prescriptions_owner_updated
    ON public.prescriptions (owner_id, updated_at, id);

CREATE INDEX IF NOT EXISTS idx_prescriptions_owner_active
    ON public.prescriptions (owner_id, prescription_date DESC)
    WHERE deleted_at IS NULL;


CREATE OR REPLACE FUNCTION public.bump_aggregate_revision()
RETURNS TRIGGER
LANGUAGE plpgsql
SET search_path = ''
AS $$
BEGIN
    NEW.updated_at := NOW();
    NEW.revision := OLD.revision + 1;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS prescriptions_bump_revision
    ON public.prescriptions;

CREATE TRIGGER prescriptions_bump_revision
BEFORE UPDATE ON public.prescriptions
FOR EACH ROW
EXECUTE FUNCTION public.bump_aggregate_revision();


-- ============================================================
-- Prescription medicines
-- ============================================================

CREATE TABLE IF NOT EXISTS public.prescription_medicines (
    id UUID PRIMARY KEY,
    prescription_id UUID NOT NULL
        REFERENCES public.prescriptions(id) ON DELETE CASCADE,
    medicine_name TEXT NOT NULL
        CHECK (length(trim(medicine_name)) > 0),
    prescribed_quantity NUMERIC(20, 6) NOT NULL
        CHECK (
            prescribed_quantity > 0
            AND prescribed_quantity <> 'NaN'::NUMERIC
        ),
    unit TEXT NOT NULL CHECK (length(trim(unit)) > 0),
    dosage TEXT NOT NULL,
    dosage_regimen TEXT NOT NULL,
    unit_price_centavos BIGINT NOT NULL
        CHECK (unit_price_centavos >= 0),
    sort_order INTEGER NOT NULL DEFAULT 0
        CHECK (sort_order >= 0),

    UNIQUE (id, prescription_id)
);

CREATE INDEX IF NOT EXISTS idx_prescription_medicines_prescription
    ON public.prescription_medicines (prescription_id, sort_order);


-- ============================================================
-- Purchase batches
-- ============================================================

CREATE TABLE IF NOT EXISTS public.purchase_batches (
    id UUID PRIMARY KEY,
    prescription_id UUID NOT NULL
        REFERENCES public.prescriptions(id) ON DELETE CASCADE,
    purchase_date DATE NOT NULL,
    notes TEXT NOT NULL DEFAULT '',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    deleted_at TIMESTAMPTZ,
    revision BIGINT NOT NULL DEFAULT 1 CHECK (revision > 0),

    UNIQUE (id, prescription_id)
);

CREATE INDEX IF NOT EXISTS idx_purchase_batches_prescription
    ON public.purchase_batches (prescription_id, purchase_date DESC);

CREATE INDEX IF NOT EXISTS idx_purchase_batches_active
    ON public.purchase_batches (prescription_id, purchase_date DESC)
    WHERE deleted_at IS NULL;

DROP TRIGGER IF EXISTS purchase_batches_bump_revision
    ON public.purchase_batches;

CREATE TRIGGER purchase_batches_bump_revision
BEFORE UPDATE ON public.purchase_batches
FOR EACH ROW
EXECUTE FUNCTION public.bump_aggregate_revision();


-- ============================================================
-- Purchase batch items
-- ============================================================

CREATE TABLE IF NOT EXISTS public.purchase_batch_items (
    id UUID PRIMARY KEY,
    purchase_batch_id UUID NOT NULL,
    prescription_id UUID NOT NULL,
    prescription_medicine_id UUID NOT NULL,
    purchased_quantity NUMERIC(20, 6) NOT NULL
        CHECK (
            purchased_quantity > 0
            AND purchased_quantity <> 'NaN'::NUMERIC
        ),
    unit_price_centavos BIGINT NOT NULL
        CHECK (unit_price_centavos >= 0),
    sort_order INTEGER NOT NULL DEFAULT 0
        CHECK (sort_order >= 0),

    FOREIGN KEY (purchase_batch_id, prescription_id)
        REFERENCES public.purchase_batches (id, prescription_id)
        ON DELETE CASCADE,

    FOREIGN KEY (prescription_medicine_id, prescription_id)
        REFERENCES public.prescription_medicines (id, prescription_id)
        ON DELETE RESTRICT,

    UNIQUE (purchase_batch_id, sort_order)
);

CREATE INDEX IF NOT EXISTS idx_purchase_batch_items_batch
    ON public.purchase_batch_items (purchase_batch_id, sort_order);

CREATE INDEX IF NOT EXISTS idx_purchase_batch_items_medicine
    ON public.purchase_batch_items (prescription_medicine_id);


-- ============================================================
-- Per-account synchronization state
-- ============================================================

CREATE TABLE IF NOT EXISTS public.account_sync_state (
    owner_id UUID PRIMARY KEY
        REFERENCES auth.users(id) ON DELETE CASCADE,
    last_change_id BIGINT NOT NULL DEFAULT 0
        CHECK (last_change_id >= 0)
);


-- ============================================================
-- Synchronization change log
-- ============================================================

CREATE TABLE IF NOT EXISTS public.sync_changes (
    owner_id UUID NOT NULL
        REFERENCES auth.users(id) ON DELETE CASCADE,
    change_id BIGINT NOT NULL,
    aggregate_type TEXT NOT NULL
        CHECK (aggregate_type IN ('PRESCRIPTION', 'PURCHASE_BATCH')),
    aggregate_id UUID NOT NULL,
    change_type TEXT NOT NULL
        CHECK (change_type IN ('UPSERT', 'DELETE')),
    aggregate_revision BIGINT NOT NULL
        CHECK (aggregate_revision > 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    PRIMARY KEY (owner_id, change_id)
);

CREATE INDEX IF NOT EXISTS idx_sync_changes_owner_cursor
    ON public.sync_changes (owner_id, change_id);


-- ============================================================
-- Synchronization operation idempotency
-- ============================================================

CREATE TABLE IF NOT EXISTS public.sync_operations (
    owner_id UUID NOT NULL
        REFERENCES auth.users(id) ON DELETE CASCADE,
    operation_id UUID NOT NULL,
    aggregate_type TEXT NOT NULL
        CHECK (aggregate_type IN ('PRESCRIPTION', 'PURCHASE_BATCH')),
    aggregate_id UUID NOT NULL,
    operation_type TEXT NOT NULL
        CHECK (operation_type IN ('UPSERT', 'DELETE')),
    payload_hash TEXT NOT NULL,
    response_body JSONB NOT NULL DEFAULT '{}'::JSONB,
    processed_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    PRIMARY KEY (owner_id, operation_id)
);


-- ============================================================
-- Row Level Security
-- ============================================================

ALTER TABLE public.profiles ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.prescriptions ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.prescription_medicines ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.purchase_batches ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.purchase_batch_items ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.account_sync_state ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.sync_changes ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.sync_operations ENABLE ROW LEVEL SECURITY;


-- Profiles

DROP POLICY IF EXISTS mdf_api_profile_owner ON public.profiles;

CREATE POLICY mdf_api_profile_owner ON public.profiles
    FOR ALL TO mdf_api
    USING (id = (SELECT private.current_user_id()))
    WITH CHECK (id = (SELECT private.current_user_id()));


-- Prescriptions

DROP POLICY IF EXISTS mdf_api_prescription_owner
    ON public.prescriptions;

CREATE POLICY mdf_api_prescription_owner ON public.prescriptions
    FOR ALL TO mdf_api
    USING (owner_id = (SELECT private.current_user_id()))
    WITH CHECK (owner_id = (SELECT private.current_user_id()));


-- Prescription medicines

DROP POLICY IF EXISTS mdf_api_prescription_medicine_owner
    ON public.prescription_medicines;

CREATE POLICY mdf_api_prescription_medicine_owner
    ON public.prescription_medicines
    FOR ALL TO mdf_api
    USING (
        EXISTS (
            SELECT 1
            FROM public.prescriptions p
            WHERE p.id = prescription_id
              AND p.owner_id = (SELECT private.current_user_id())
        )
    )
    WITH CHECK (
        EXISTS (
            SELECT 1
            FROM public.prescriptions p
            WHERE p.id = prescription_id
              AND p.owner_id = (SELECT private.current_user_id())
        )
    );


-- Purchase batches

DROP POLICY IF EXISTS mdf_api_purchase_batch_owner
    ON public.purchase_batches;

CREATE POLICY mdf_api_purchase_batch_owner
    ON public.purchase_batches
    FOR ALL TO mdf_api
    USING (
        EXISTS (
            SELECT 1
            FROM public.prescriptions p
            WHERE p.id = prescription_id
              AND p.owner_id = (SELECT private.current_user_id())
        )
    )
    WITH CHECK (
        EXISTS (
            SELECT 1
            FROM public.prescriptions p
            WHERE p.id = prescription_id
              AND p.owner_id = (SELECT private.current_user_id())
        )
    );


-- Purchase batch items

DROP POLICY IF EXISTS mdf_api_purchase_item_owner
    ON public.purchase_batch_items;

CREATE POLICY mdf_api_purchase_item_owner
    ON public.purchase_batch_items
    FOR ALL TO mdf_api
    USING (
        EXISTS (
            SELECT 1
            FROM public.prescriptions p
            WHERE p.id = prescription_id
              AND p.owner_id = (SELECT private.current_user_id())
        )
    )
    WITH CHECK (
        EXISTS (
            SELECT 1
            FROM public.prescriptions p
            WHERE p.id = prescription_id
              AND p.owner_id = (SELECT private.current_user_id())
        )
    );


-- Account synchronization state

DROP POLICY IF EXISTS mdf_api_sync_state_owner
    ON public.account_sync_state;

CREATE POLICY mdf_api_sync_state_owner
    ON public.account_sync_state
    FOR ALL TO mdf_api
    USING (owner_id = (SELECT private.current_user_id()))
    WITH CHECK (owner_id = (SELECT private.current_user_id()));


-- Synchronization changes

DROP POLICY IF EXISTS mdf_api_sync_changes_owner
    ON public.sync_changes;

CREATE POLICY mdf_api_sync_changes_owner
    ON public.sync_changes
    FOR ALL TO mdf_api
    USING (owner_id = (SELECT private.current_user_id()))
    WITH CHECK (owner_id = (SELECT private.current_user_id()));


-- Synchronization operations

DROP POLICY IF EXISTS mdf_api_sync_operations_owner
    ON public.sync_operations;

CREATE POLICY mdf_api_sync_operations_owner
    ON public.sync_operations
    FOR ALL TO mdf_api
    USING (owner_id = (SELECT private.current_user_id()))
    WITH CHECK (owner_id = (SELECT private.current_user_id()));


-- ============================================================
-- Database permissions
-- ============================================================

GRANT USAGE ON SCHEMA public TO mdf_api;

GRANT SELECT, INSERT, UPDATE, DELETE
ON public.profiles,
   public.prescriptions,
   public.prescription_medicines,
   public.purchase_batches,
   public.purchase_batch_items,
   public.account_sync_state,
   public.sync_changes,
   public.sync_operations
TO mdf_api;

REVOKE ALL ON public.profiles,
              public.prescriptions,
              public.prescription_medicines,
              public.purchase_batches,
              public.purchase_batch_items,
              public.account_sync_state,
              public.sync_changes,
              public.sync_operations
FROM anon, authenticated;
