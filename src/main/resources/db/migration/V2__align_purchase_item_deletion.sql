-- Align cloud deletion behavior with the Android Room model:
-- deleting a prescription medicine also deletes purchase items referencing it.
-- Locate the existing FK by its referenced table rather than relying on the
-- automatically generated (and potentially truncated) PostgreSQL constraint name.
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
    ON DELETE CASCADE;
