package vn.sunvibe.property.core.infrastructure.persistence.adapter;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import vn.sunvibe.property.core.application.shared.external.persistence.LoadedRowsPort;

/**
 * JPA implementation of {@link LoadedRowsPort}: clears the persistence context, which every module shares and open-in-view keeps
 * for the whole request. A clear also drops the changes that are not written yet. A transaction that only reads has none; any
 * other could lose them without a word, so that is refused, and so is a read that runs inside a command's transaction.
 */
@Component
public class LoadedRowsAdapter implements LoadedRowsPort {

    @PersistenceContext
    private EntityManager entityManager;

    @Override
    public void release() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException("Loaded rows are let go only in a transaction that is read-only.");
        }
        entityManager.clear();
    }
}
