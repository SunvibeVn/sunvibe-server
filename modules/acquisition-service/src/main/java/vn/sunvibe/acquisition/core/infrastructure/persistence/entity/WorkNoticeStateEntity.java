package vn.sunvibe.acquisition.core.infrastructure.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.time.LocalDate;

/**
 * JPA Entity - WorkNoticeStateEntity
 * Table: owner_lead_work_notice_state
 * <p>
 * One row, written by the migration that created the table (acquisition-owner-lead-queue-ui DS-D13).
 */
@Entity
@Table(name = "owner_lead_work_notice_state")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class WorkNoticeStateEntity {

    /** The id of the only row. */
    public static final short ONLY_ID = 1;

    @Id
    @Column(name = "id")
    private Short id;

    @Column(name = "covered_until")
    private Instant coveredUntil;

    @Column(name = "counted_on")
    private LocalDate countedOn;

    @Column(name = "notices", nullable = false)
    private int notices;

    @Column(name = "unassigned_notices", nullable = false)
    private int unassignedNotices;
}
