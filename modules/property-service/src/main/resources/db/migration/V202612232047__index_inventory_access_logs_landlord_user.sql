-- property-create paper-owner spec 8.3 file 18 (7.6). The attempts of one user, for their limit. As in the file before,
-- a query has to spell the four actions as literals.
-- Lock: SHARE on inventory_access_logs, so writes wait for one index.
-- Plain index: 40 rows on staging-local on 2026-12-23, below 100,000.
SET LOCAL lock_timeout = '5s';

CREATE INDEX idx_inventory_access_logs_landlord_user ON inventory_access_logs (user_id, accessed_at)
    WHERE action IN ('LANDLORD_EVIDENCE_TRIED', 'LANDLORD_CONTACT_TRIED', 'LANDLORD_PHONE_REFUSED',
        'PAPER_CHECK_DENIED');
