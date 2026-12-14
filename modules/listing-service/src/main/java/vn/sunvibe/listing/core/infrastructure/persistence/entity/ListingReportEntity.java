package vn.sunvibe.listing.core.infrastructure.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import vn.sunvibe.listing.core.domain.model.report.ListingReportCategory;
import vn.sunvibe.listing.core.domain.model.report.ListingReportSource;
import vn.sunvibe.listing.core.domain.model.report.ReporterContactType;

import java.time.Instant;

/**
 * JPA Entity - one stored report of a listing by a visitor (listing-detail E07-S2 spec 4.2, E07S2-D6, D18): its id a
 * ULID the application draws. Insert-only, never read back in this slice. Its content is private (listing BR-13), so
 * {@link #toString()} shows the id only.
 */
@Entity
@Table(name = "listing_reports")
@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ListingReportEntity {

    @Id
    @Column(name = "id", length = 26)
    private String id;

    @Column(name = "listing_id", nullable = false, length = 26)
    private String listingId;

    @Column(name = "live_revision_no")
    private Integer liveRevisionNo;

    @Enumerated(EnumType.STRING)
    @Column(name = "category", nullable = false, length = 30)
    private ListingReportCategory category;

    @Column(name = "description", length = 1000)
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(name = "contact_type", length = 10)
    private ReporterContactType contactType;

    @Column(name = "contact_value", length = 254)
    private String contactValue;

    @Column(name = "consent_notice_version", length = 40)
    private String consentNoticeVersion;

    @Column(name = "consent_purpose", length = 40)
    private String consentPurpose;

    @Column(name = "consent_accepted_at")
    private Instant consentAcceptedAt;

    @Column(name = "user_agent_hash", length = 64)
    private String userAgentHash;

    @Column(name = "ip_hash", nullable = false, length = 64)
    private String ipHash;

    @Enumerated(EnumType.STRING)
    @Column(name = "source", nullable = false, length = 20)
    private ListingReportSource source;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Override
    public String toString() {
        return "ListingReportEntity[" + id + "]";
    }
}
