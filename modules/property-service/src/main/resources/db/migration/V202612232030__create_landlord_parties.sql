-- property-create paper-owner spec 8.3 file 1 (4.2, 8.4). The landlord of a paper-owned property: a person who signs on
-- paper and has no account, so a row here is no user and holds no identity number (ADR-005 Amendment 2026-12-11).
-- full_name and phone are the contact in use; pending_name and pending_phone wait for a recheck, which recheck_since
-- marks. checked_at says when somebody independent first verified the contact. stops counts how often the landlord
-- stopped everything, and a proof copies it: a proof with a lower count is dead. discarded_at frees the phone of a
-- record that is not used (4.1); forgotten_at says that name and phone were erased. version is the optimistic check of
-- a manager's command. The columns *_by_user_id name staff accounts of auth-service (no FK across modules).
-- chk_landlord_parties_typers, and the part about recheck_since in chk_landlord_parties_discarded_unchecked, go beyond
-- the text of 8.4: they refuse rows that 4.2 and 4.4 never write (plan P1-D10).
-- Lock: none, the table is new.
CREATE TABLE landlord_parties (
    id VARCHAR(26) NOT NULL,
    full_name VARCHAR(100),
    phone VARCHAR(16),
    state VARCHAR(10) NOT NULL,
    stops INTEGER NOT NULL DEFAULT 0,
    checked_at TIMESTAMP WITH TIME ZONE,
    recheck_since TIMESTAMP WITH TIME ZONE,
    pending_name VARCHAR(100),
    pending_phone VARCHAR(16),
    created_by_user_id VARCHAR(26) NOT NULL,
    name_by_user_id VARCHAR(26),
    phone_by_user_id VARCHAR(26),
    pending_name_by_user_id VARCHAR(26),
    pending_phone_by_user_id VARCHAR(26),
    discarded_at TIMESTAMP WITH TIME ZONE,
    forgotten_at TIMESTAMP WITH TIME ZONE,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT landlord_parties_pkey PRIMARY KEY (id),
    CONSTRAINT chk_landlord_parties_state CHECK (state IN ('ACTIVE', 'STOPPED')),
    CONSTRAINT chk_landlord_parties_phone CHECK (phone ~ '^\+84[0-9]{9}$'),
    CONSTRAINT chk_landlord_parties_pending_phone CHECK (pending_phone ~ '^\+84[0-9]{9}$'),
    CONSTRAINT chk_landlord_parties_pending_recheck CHECK (
        recheck_since IS NOT NULL OR num_nonnulls(pending_name, pending_phone) = 0),
    CONSTRAINT chk_landlord_parties_phone_present CHECK (
        phone IS NOT NULL OR recheck_since IS NOT NULL OR forgotten_at IS NOT NULL OR checked_at IS NULL),
    CONSTRAINT chk_landlord_parties_name_present CHECK (full_name IS NOT NULL OR forgotten_at IS NOT NULL),
    CONSTRAINT chk_landlord_parties_discarded_unchecked CHECK (
        discarded_at IS NULL OR num_nonnulls(checked_at, recheck_since) = 0),
    CONSTRAINT chk_landlord_parties_typers CHECK (
        (full_name IS NULL OR name_by_user_id IS NOT NULL)
        AND (phone IS NULL OR phone_by_user_id IS NOT NULL)
        AND (pending_name IS NULL OR pending_name_by_user_id IS NOT NULL)
        AND (pending_phone IS NULL OR pending_phone_by_user_id IS NOT NULL))
);

CREATE UNIQUE INDEX uq_landlord_parties_phone ON landlord_parties (phone) WHERE discarded_at IS NULL;
CREATE UNIQUE INDEX uq_landlord_parties_pending_phone ON landlord_parties (pending_phone)
    WHERE pending_phone IS NOT NULL;
CREATE INDEX idx_landlord_parties_to_forget ON landlord_parties (discarded_at)
    WHERE discarded_at IS NOT NULL AND (full_name IS NOT NULL OR phone IS NOT NULL);
CREATE INDEX idx_landlord_parties_discarded_phone ON landlord_parties (phone) WHERE discarded_at IS NOT NULL;
CREATE INDEX idx_landlord_parties_unchecked ON landlord_parties (id)
    WHERE checked_at IS NULL AND discarded_at IS NULL;
