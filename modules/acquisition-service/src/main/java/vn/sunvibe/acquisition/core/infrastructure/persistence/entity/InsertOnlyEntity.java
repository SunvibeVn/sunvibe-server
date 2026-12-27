package vn.sunvibe.acquisition.core.infrastructure.persistence.entity;

import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Transient;
import org.springframework.data.domain.Persistable;

/**
 * A row that is only ever added, under a number the application draws: the histories and logs of acquisition.
 * A row built in code is new, so saving it is a plain insert, one statement, and the primary key refuses an id that is
 * there; the transaction that writes the row ends with that. A loaded row is not new.
 */
@MappedSuperclass
public abstract class InsertOnlyEntity implements Persistable<Long> {

    /** False for a row built in code; set once the row is loaded or stored. Not a column. */
    @Transient
    private boolean stored;

    @Override
    public boolean isNew() {
        return !stored;
    }

    @PostLoad
    @PostPersist
    void markStored() {
        stored = true;
    }
}
