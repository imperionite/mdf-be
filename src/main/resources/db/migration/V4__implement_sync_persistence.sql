-- V4: Implement transaction-safe change snapshots and protect purchase history.
-- V1-V3 are intentionally left unchanged.

-- A medicine referenced by a purchase item must not be physically deleted.
-- This prevents prescription edits from cascading into historical purchases.
DO $$
DECLARE
    existing_constraint RECORD;
BEGIN
    FOR existing_constraint IN
        SELECT conname
        FROM pg_constraint
        WHERE conrelid = 'public.purchase_batch_items'::regclass
          AND confrelid = 'public.prescription_medicines'::regclass
          AND contype = 'f'
    LOOP
        EXECUTE format(
            'ALTER TABLE public.purchase_batch_items DROP CONSTRAINT %I',
            existing_constraint.conname
        );
    END LOOP;
END;
$$;

ALTER TABLE public.purchase_batch_items
    ADD CONSTRAINT fk_purchase_items_prescription_medicine
    FOREIGN KEY (prescription_medicine_id, prescription_id)
    REFERENCES public.prescription_medicines (id, prescription_id)
    ON DELETE RESTRICT;

-- Allocate one monotonically increasing change ID per account. The row lock
-- serializes concurrent writers for the same account while allowing different
-- accounts to proceed independently.
CREATE OR REPLACE FUNCTION private.record_sync_change(
    p_aggregate_type TEXT,
    p_aggregate_id UUID,
    p_change_type TEXT
)
RETURNS BIGINT
LANGUAGE plpgsql
SECURITY INVOKER
SET search_path = ''
AS $$
DECLARE
    v_owner_id UUID := private.current_user_id();
    v_revision BIGINT;
    v_payload JSONB;
    v_change_id BIGINT;
BEGIN
    IF v_owner_id IS NULL THEN
        RAISE EXCEPTION 'Authenticated account context is required.';
    END IF;

    IF p_aggregate_type IS NULL OR p_aggregate_type NOT IN ('PRESCRIPTION', 'PURCHASE_BATCH') THEN
        RAISE EXCEPTION 'Unsupported aggregate type.';
    END IF;

    IF p_change_type IS NULL OR p_change_type NOT IN ('UPSERT', 'DELETE') THEN
        RAISE EXCEPTION 'Unsupported change type.';
    END IF;

    IF p_aggregate_type = 'PRESCRIPTION' THEN
        SELECT p.revision,
               CASE WHEN p.deleted_at IS NULL AND p_change_type = 'UPSERT'
                    THEN jsonb_build_object(
                        'id', p.id::TEXT,
                        'physicianName', p.physician_name,
                        'prescriptionDate', p.prescription_date::TEXT,
                        'notes', p.notes,
                        'revision', p.revision,
                        'medicines', COALESCE((
                            SELECT jsonb_agg(jsonb_build_object(
                                'id', pm.id::TEXT,
                                'medicineName', pm.medicine_name,
                                'prescribedQuantity', pm.prescribed_quantity,
                                'unit', pm.unit,
                                'dosage', pm.dosage,
                                'dosageRegimen', pm.dosage_regimen,
                                'unitPriceCentavos', pm.unit_price_centavos,
                                'sortOrder', pm.sort_order
                            ) ORDER BY pm.sort_order, pm.id)
                            FROM public.prescription_medicines pm
                            WHERE pm.prescription_id = p.id
                        ), '[]'::JSONB)
                    )
                    ELSE NULL END
          INTO v_revision, v_payload
          FROM public.prescriptions p
         WHERE p.id = p_aggregate_id
           AND p.owner_id = v_owner_id;
    ELSE
        SELECT pb.revision,
               CASE WHEN pb.deleted_at IS NULL
                          AND p.deleted_at IS NULL
                          AND p_change_type = 'UPSERT'
                    THEN jsonb_build_object(
                        'id', pb.id::TEXT,
                        'prescriptionId', pb.prescription_id::TEXT,
                        'purchaseDate', pb.purchase_date::TEXT,
                        'notes', pb.notes,
                        'revision', pb.revision,
                        'items', COALESCE((
                            SELECT jsonb_agg(jsonb_build_object(
                                'id', pbi.id::TEXT,
                                'prescriptionMedicineId', pbi.prescription_medicine_id::TEXT,
                                'purchasedQuantity', pbi.purchased_quantity,
                                'unitPriceCentavos', pbi.unit_price_centavos,
                                'sortOrder', pbi.sort_order
                            ) ORDER BY pbi.sort_order, pbi.id)
                            FROM public.purchase_batch_items pbi
                            WHERE pbi.purchase_batch_id = pb.id
                        ), '[]'::JSONB)
                    )
                    ELSE NULL END
          INTO v_revision, v_payload
          FROM public.purchase_batches pb
          JOIN public.prescriptions p ON p.id = pb.prescription_id
         WHERE pb.id = p_aggregate_id
           AND p.owner_id = v_owner_id;
    END IF;

    IF v_revision IS NULL THEN
        RAISE EXCEPTION 'Aggregate not found for authenticated account.';
    END IF;

    IF p_change_type = 'UPSERT' AND v_payload IS NULL THEN
        RAISE EXCEPTION 'A deleted aggregate cannot produce an UPSERT snapshot.';
    END IF;

    INSERT INTO public.account_sync_state(owner_id, last_change_id)
    VALUES (v_owner_id, 0)
    ON CONFLICT (owner_id) DO NOTHING;

    SELECT state.last_change_id
      INTO v_change_id
      FROM public.account_sync_state state
     WHERE state.owner_id = v_owner_id
     FOR UPDATE;

    v_change_id := v_change_id + 1;

    UPDATE public.account_sync_state
       SET last_change_id = v_change_id
     WHERE owner_id = v_owner_id;

    INSERT INTO public.sync_changes(
        owner_id, change_id, aggregate_type, aggregate_id,
        change_type, aggregate_revision, payload
    ) VALUES (
        v_owner_id, v_change_id, p_aggregate_type, p_aggregate_id,
        p_change_type, v_revision, v_payload
    );

    RETURN v_change_id;
END;
$$;

REVOKE ALL ON FUNCTION private.record_sync_change(TEXT, UUID, TEXT) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION private.record_sync_change(TEXT, UUID, TEXT) TO mdf_api;

-- Enforce snapshot shape for all rows going forward. V3 deliberately used
-- NOT VALID for compatibility; validate after its backfill has completed.
ALTER TABLE public.sync_changes
    VALIDATE CONSTRAINT chk_sync_changes_payload_matches_type;
