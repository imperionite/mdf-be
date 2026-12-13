
-- V3: Prepare immutable snapshots for incremental synchronization.
--
-- Each sync_changes row represents one aggregate change. UPSERT events
-- retain a complete JSON snapshot so later updates cannot change the
-- contents of an earlier pull event. DELETE events retain a null payload.

ALTER TABLE public.sync_changes
    ADD COLUMN payload JSONB;

-- Pull pagination already uses (owner_id, change_id). This index also
-- supports aggregate history lookups and diagnostics.
CREATE INDEX IF NOT EXISTS idx_sync_changes_aggregate_history
    ON public.sync_changes (
        owner_id,
        aggregate_type,
        aggregate_id,
        change_id DESC
    );

CREATE INDEX IF NOT EXISTS idx_sync_operations_processed_at
    ON public.sync_operations (owner_id, processed_at);

-- Existing cloud data must be visible to devices performing their first
-- pull. Ensure each account with existing aggregates has a sync state row.
INSERT INTO public.account_sync_state (owner_id, last_change_id)
SELECT DISTINCT owner_id, 0
FROM (
    SELECT owner_id
    FROM public.prescriptions

    UNION

    SELECT p.owner_id
    FROM public.purchase_batches pb
    JOIN public.prescriptions p ON p.id = pb.prescription_id
) existing_owners
ON CONFLICT (owner_id) DO NOTHING;

-- Build one initial event for every existing aggregate.
-- Soft-deleted aggregates are emitted as DELETE events.
WITH aggregate_snapshots AS (
    SELECT
        p.owner_id,
        'PRESCRIPTION'::TEXT AS aggregate_type,
        p.id AS aggregate_id,
        CASE
            WHEN p.deleted_at IS NULL THEN 'UPSERT'
            ELSE 'DELETE'
        END AS change_type,
        p.revision AS aggregate_revision,
        CASE
            WHEN p.deleted_at IS NOT NULL THEN NULL
            ELSE jsonb_build_object(
                'id', p.id::TEXT,
                'physicianName', p.physician_name,
                'prescriptionDate', p.prescription_date::TEXT,
                'notes', p.notes,
                'revision', p.revision,
                'medicines', COALESCE(
                    (
                        SELECT jsonb_agg(
                            jsonb_build_object(
                                'id', pm.id::TEXT,
                                'medicineName', pm.medicine_name,
                                'prescribedQuantity', pm.prescribed_quantity,
                                'unit', pm.unit,
                                'dosage', pm.dosage,
                                'dosageRegimen', pm.dosage_regimen,
                                'unitPriceCentavos', pm.unit_price_centavos,
                                'sortOrder', pm.sort_order
                            )
                            ORDER BY pm.sort_order, pm.id
                        )
                        FROM public.prescription_medicines pm
                        WHERE pm.prescription_id = p.id
                    ),
                    '[]'::JSONB
                )
            )
        END AS payload
    FROM public.prescriptions p

    UNION ALL

    SELECT
        p.owner_id,
        'PURCHASE_BATCH'::TEXT AS aggregate_type,
        pb.id AS aggregate_id,
        CASE
            WHEN pb.deleted_at IS NOT NULL OR p.deleted_at IS NOT NULL
                THEN 'DELETE'
            ELSE 'UPSERT'
        END AS change_type,
        pb.revision AS aggregate_revision,
        CASE
            WHEN pb.deleted_at IS NOT NULL OR p.deleted_at IS NOT NULL
                THEN NULL
            ELSE jsonb_build_object(
                'id', pb.id::TEXT,
                'prescriptionId', pb.prescription_id::TEXT,
                'purchaseDate', pb.purchase_date::TEXT,
                'notes', pb.notes,
                'revision', pb.revision,
                'items', COALESCE(
                    (
                        SELECT jsonb_agg(
                            jsonb_build_object(
                                'id', pbi.id::TEXT,
                                'prescriptionMedicineId',
                                    pbi.prescription_medicine_id::TEXT,
                                'purchasedQuantity', pbi.purchased_quantity,
                                'unitPriceCentavos', pbi.unit_price_centavos,
                                'sortOrder', pbi.sort_order
                            )
                            ORDER BY pbi.sort_order, pbi.id
                        )
                        FROM public.purchase_batch_items pbi
                        WHERE pbi.purchase_batch_id = pb.id
                    ),
                    '[]'::JSONB
                )
            )
        END AS payload
    FROM public.purchase_batches pb
    JOIN public.prescriptions p
        ON p.id = pb.prescription_id
),
numbered_snapshots AS (
    SELECT
        snapshots.*,
        state.last_change_id
            + ROW_NUMBER() OVER (
                PARTITION BY snapshots.owner_id
                ORDER BY
                    snapshots.aggregate_type,
                    snapshots.aggregate_id
            ) AS allocated_change_id
    FROM aggregate_snapshots snapshots
    JOIN public.account_sync_state state
        ON state.owner_id = snapshots.owner_id
)
INSERT INTO public.sync_changes (
    owner_id,
    change_id,
    aggregate_type,
    aggregate_id,
    change_type,
    aggregate_revision,
    payload
)
SELECT
    owner_id,
    allocated_change_id,
    aggregate_type,
    aggregate_id,
    change_type,
    aggregate_revision,
    payload
FROM numbered_snapshots;

-- Advance each account's cursor to the last allocated change ID.
UPDATE public.account_sync_state state
SET last_change_id = COALESCE(
    (
        SELECT MAX(changes.change_id)
        FROM public.sync_changes changes
        WHERE changes.owner_id = state.owner_id
    ),
    state.last_change_id
);

-- New change-log writes must contain a snapshot for UPSERT and must not
-- contain one for DELETE. NOT VALID preserves compatibility with any
-- historical rows that may predate this migration while enforcing the
-- rule for new and updated rows.
ALTER TABLE public.sync_changes
    ADD CONSTRAINT chk_sync_changes_payload_matches_type
    CHECK (
        (change_type = 'UPSERT' AND payload IS NOT NULL)
        OR
        (change_type = 'DELETE' AND payload IS NULL)
    )
    NOT VALID;

