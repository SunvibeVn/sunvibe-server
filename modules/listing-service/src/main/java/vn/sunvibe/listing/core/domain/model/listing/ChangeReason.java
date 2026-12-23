package vn.sunvibe.listing.core.domain.model.listing;

/**
 * Why a revision is returned for changes (listing-publish BR-7; E06-S4 spec E06S4-D6, E06-S13 spec 5.1), a closed list in
 * BR-7's order.
 */
public enum ChangeReason {
    /** "nội dung sai với căn" */
    CONTENT_MISMATCH,
    /** "ảnh không đạt": the reviewer names the photos, which may not be used again (BR-5) */
    PHOTO_NOT_ACCEPTED,
    /** "ảnh ngoài phạm vi đồng ý": no photo is named or marked, the photo itself is fine */
    PHOTO_OUTSIDE_CONSENT,
    /** "văn bản vi phạm quy tắc", the fee names of the terms included */
    TEXT_RULE_VIOLATION,
    /** "thiếu thông tin" */
    MISSING_INFORMATION,
    /** "điều kiện thuê không khớp phiên bản thỏa thuận" */
    TERMS_MISMATCH,
    /** "khác (ghi rõ)": the note says what */
    OTHER
}
