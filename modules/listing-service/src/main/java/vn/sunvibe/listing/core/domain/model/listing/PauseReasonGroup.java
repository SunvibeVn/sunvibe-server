package vn.sunvibe.listing.core.domain.model.listing;

/**
 * Why a listing is paused (listing-publish BR-12; E06-S8 spec E06S8-D3): the brief's closed list, its words as codes.
 */
public enum PauseReasonGroup {
    /** "chủ xin hoãn": the person letting the unit asked to wait. */
    OWNER_DEFERRAL,
    /** "đang sửa nội dung hay ảnh": the content or the photos are being edited. */
    CONTENT_EDIT,
    /** "khác". */
    OTHER
}
