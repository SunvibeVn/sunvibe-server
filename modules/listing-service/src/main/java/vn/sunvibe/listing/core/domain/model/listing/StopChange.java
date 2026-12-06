package vn.sunvibe.listing.core.domain.model.listing;

/**
 * The one stop record a command opens or closes, as the repository writes it in the listing's guarded write
 * (listing-publish E06-S8 spec E06S8-D4, D5; plan E06S8-P2), as {@link RevisionChange} carries a revision.
 */
public sealed interface StopChange {

    /** A new pause, inserted. */
    record PauseOpened(PauseRecord pause) implements StopChange {

        public PauseOpened {
            if (pause == null || !pause.open()) {
                throw new IllegalArgumentException("a pause is inserted open");
            }
        }
    }

    /** An open pause closed by a resume. */
    record PauseClosed(PauseRecord pause) implements StopChange {

        public PauseClosed {
            if (pause == null || pause.open()) {
                throw new IllegalArgumentException("a closed pause carries its resume");
            }
        }
    }

    /** A new takedown, inserted. */
    record TakedownOpened(TakedownRecord takedown) implements StopChange {

        public TakedownOpened {
            if (takedown == null || !takedown.open()) {
                throw new IllegalArgumentException("a takedown is inserted open");
            }
        }
    }

    /** An open takedown closed by a reinstatement. */
    record TakedownClosed(TakedownRecord takedown) implements StopChange {

        public TakedownClosed {
            if (takedown == null || takedown.open()) {
                throw new IllegalArgumentException("a closed takedown carries its reinstatement");
            }
        }
    }

    /**
     * The listing's one archive record, inserted (listing-publish E06-S9 spec E06S9-D4, D5); the open pause and the open
     * takedown stay as they are.
     */
    record Archived(ArchiveRecord archive) implements StopChange {

        public Archived {
            if (archive == null) {
                throw new IllegalArgumentException("an archive change carries its record");
            }
        }
    }
}
