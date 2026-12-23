-- property-create paper-owner spec 8.3 file 17 (7.2, 7.6). The attempts of one lead, for its limit and for the signals
-- of a check. Only the four actions that are looked up are indexed; a query has to spell them as literals to use it.
-- Lock: SHARE on inventory_access_logs, so writes wait for one index.
-- Plain index: 40 rows on staging-local on 2026-12-23, below 100,000.
SET LOCAL lock_timeout = '5s';

CREATE INDEX idx_inventory_access_logs_landlord_lead ON inventory_access_logs (lead_id, accessed_at)
    WHERE action IN ('LANDLORD_EVIDENCE_TRIED', 'LANDLORD_CONTACT_TRIED', 'LANDLORD_PHONE_REFUSED',
        'PAPER_CHECK_DENIED');
