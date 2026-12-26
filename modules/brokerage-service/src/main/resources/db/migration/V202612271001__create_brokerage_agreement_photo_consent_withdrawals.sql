-- What staff recorded when the owner withdrew or narrowed the photo permission outside the site (brokerage-agreement US-7
-- AC-1, BR-9, BR-16, E-17; E05-S9b spec S9b-D1, S9b-D2): one row per record, which items, the day the owner said it, how
-- it came and from whom, who recorded it and when. Append-only: written and read only through
-- AgreementPhotoConsentWithdrawalDomainRepository, in the agreement's transaction; no application path edits or deletes
-- a row. The agreement row holds the latest day per item (the file before), which is what decides the answer.
-- recorded_by names a user of another module and is a plain id. The day, the channel and the source are private (BR-17):
-- never in a history row, a log line, an error or an outbox payload; no retention rule exists yet (brief Q-2, register
-- SV-117).
-- A record goes with its agreement (ON DELETE CASCADE), as the suspension records do; no application path deletes an
-- agreement. idx_brokerage_agreement_photo_consent_withdrawals_agreement indexes the foreign key with the detail's
-- newest-first order.
-- Cost on a populated table (flyway.md): the new table is empty, so its index builds at once; its foreign key takes a
-- SHARE ROW EXCLUSIVE lock on brokerage_agreements, which blocks the inserts, updates and deletes of agreements (not
-- their reads) until this file commits. lock_timeout bounds the wait for it, and the file holds only the table and its
-- index, so the lock is held for milliseconds once granted.
SET LOCAL lock_timeout = '5s';

CREATE TABLE brokerage_agreement_photo_consent_withdrawals (
    id VARCHAR(26) NOT NULL,
    agreement_id VARCHAR(26) NOT NULL,
    withdrawal_type VARCHAR(10) NOT NULL,
    reported_on DATE NOT NULL,
    channel VARCHAR(20) NOT NULL,
    source VARCHAR(500) NOT NULL,
    recorded_by VARCHAR(26) NOT NULL,
    recorded_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT pk_brokerage_agreement_photo_consent_withdrawals PRIMARY KEY (id),
    CONSTRAINT fk_brokerage_agreement_photo_consent_withdrawals_agreement FOREIGN KEY (agreement_id)
        REFERENCES brokerage_agreements (id) ON DELETE CASCADE,
    CONSTRAINT ck_brokerage_agreement_photo_consent_withdrawals_type
        CHECK (withdrawal_type IN ('INTERIOR', 'EXTERIOR', 'BOTH')),
    CONSTRAINT ck_brokerage_agreement_photo_consent_withdrawals_reported_on
        CHECK (reported_on >= DATE '2000-01-01'),
    CONSTRAINT ck_brokerage_agreement_photo_consent_withdrawals_channel
        CHECK (channel IN ('PHONE_CALL', 'IN_PERSON', 'MESSAGE', 'EMAIL', 'OTHER'))
);

CREATE INDEX idx_brokerage_agreement_photo_consent_withdrawals_agreement
    ON brokerage_agreement_photo_consent_withdrawals (agreement_id, recorded_at DESC);

COMMENT ON TABLE brokerage_agreement_photo_consent_withdrawals IS
    'Withdrawals of the photo permission that the owner reported outside the site (brokerage-agreement US-7, BR-9). '
    'Private values (BR-17): the reported day, the channel and the source. No retention policy yet (brief Q-2, SV-117).';
