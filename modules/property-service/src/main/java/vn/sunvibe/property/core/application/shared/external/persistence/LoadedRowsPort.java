package vn.sunvibe.property.core.application.shared.external.persistence;

/**
 * The rows that the transaction of a read has loaded, those of every module included, for a read that takes its rows in parts.
 */
public interface LoadedRowsPort {

    /**
     * Lets go of every row loaded so far, and of every change that is not written yet, whichever module made it. So it is for a
     * transaction that only reads, and an exception in any other.
     */
    void release();
}
