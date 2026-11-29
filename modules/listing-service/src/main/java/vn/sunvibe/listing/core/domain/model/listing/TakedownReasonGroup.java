package vn.sunvibe.listing.core.domain.model.listing;

/**
 * Why a listing is urgently unpublished (listing-publish BR-12; E06-S8 spec E06S8-D3): the brief's closed list of safety
 * reasons, its words as codes.
 */
public enum TakedownReasonGroup {
    /** "nghi gian lận". */
    SUSPECTED_FRAUD,
    /** "khiếu nại". */
    COMPLAINT,
    /** "sai dữ liệu nghiêm trọng". */
    SERIOUS_DATA_ERROR,
    /** "chủ báo khẩn". */
    OWNER_URGENT_REPORT
}
