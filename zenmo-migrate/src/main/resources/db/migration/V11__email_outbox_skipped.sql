-- SKIPPED (#77): when its turn came there was nothing to send any more, e.g. the user had already confirmed the address.
ALTER TABLE email_outbox
    DROP CONSTRAINT email_outbox_status_check,
    ADD CONSTRAINT email_outbox_status_check CHECK (status IN ('PENDING', 'SENT', 'FAILED', 'SKIPPED'));
