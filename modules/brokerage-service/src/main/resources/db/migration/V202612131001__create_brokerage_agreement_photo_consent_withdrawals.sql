-- The photo permission withdrawals of an agreement (brokerage-agreement E05-S9a spec S9a-D2, S9a-D7; US-7 AC-1, BR-9,
-- BR-16, BR-17): one row per withdrawal staff recorded, the item (interior, exterior or both), the date the owner said
-- it, how it reached Sunvibe, its source in words, who recorded it and when. The agreement row holds the latest date per
-- item; these rows hold what was said and by whom, written and read only through
-- AgreementPhotoConsentWithdrawalDomainRepository in the agreement's transaction. recorded_by names a user of another
-- module and is a plain id. The date, the channel and the source are private (BR-17): never in a history row, a log
-- line, an error or an outbox payload; no retention rule exists yet (brief Q-2, register SV-117).
-- A record goes with its agreement (ON DELETE CASCADE), as the suspension records do; no application path deletes an
-- agreement. idx_brokerage_agreement_photo_consent_withdrawals_agreement indexes the foreign key with the detail's
-- newest-first order. Every CHECK is created with the table, so no constraint is left NOT VALID.
-- Cost on a populated table (flyway.md, spec S9a-D2): the new table is empty, so its index builds at once; its foreign
-- key takes a SHARE ROW EXCLUSIVE lock on brokerage_agreements, which blocks the inserts, updates and deletes of
-- agreements (not their reads) until this file commits. lock_timeout bounds the wait for it, and the file holds only the
-- table and its index, so the lock is held for milliseconds once granted.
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
    'Photo permission withdrawals of a brokerage agreement (brokerage-agreement BR-9). Private values (BR-17): the '
    'reported date, the channel and the source. No retention policy yet (brief Q-2, SV-117).';
