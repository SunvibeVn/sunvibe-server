package vn.sunvibe.property.core.application.service.area;

import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.SmartTransactionObject;
import org.springframework.transaction.support.TransactionTemplate;
import vn.sunvibe.property.core.application.usecase.area.AdministrativeAreaQueryUseCase;
import vn.sunvibe.property.core.testsupport.InMemoryAdministrativeAreaDomainRepository;
import vn.sunvibe.shared.exception.ResourceNotFoundException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * SV-103 (CORE-12): the adapter in app turns "province not found" into an empty answer, after the exception has crossed
 * this service's transaction boundary. A read that found nothing must leave the caller's transaction usable; otherwise
 * the caller's commit fails with UnexpectedRollbackException. Uses Spring's own transaction interceptor.
 */
class AdministrativeAreaQueryTransactionTest {

    private final RecordingTransactionManager transactions = new RecordingTransactionManager();
    private final AdministrativeAreaQueryUseCase areas = transactional(
            new AdministrativeAreaQueryService(new InMemoryAdministrativeAreaDomainRepository()));

    @Test
    void unknownProvince_caughtByTheCaller_leavesTheCallersTransactionCommittable() {
        String answer = new TransactionTemplate(transactions).execute(status -> {
            assertThrows(ResourceNotFoundException.class, () -> areas.findWards("99"));
            return "saved";
        });

        assertEquals("saved", answer);
        assertEquals(1, transactions.commits);
        assertEquals(0, transactions.rollbacks);
    }

    private AdministrativeAreaQueryUseCase transactional(AdministrativeAreaQueryService service) {
        ProxyFactory proxy = new ProxyFactory(service);
        proxy.addAdvice(new TransactionInterceptor(transactions, new AnnotationTransactionAttributeSource()));
        return (AdministrativeAreaQueryUseCase) proxy.getProxy();
    }

    /** One transaction at a time, without a resource: the rollback-only mark and the joins are Spring's own rules. */
    private static final class RecordingTransactionManager extends AbstractPlatformTransactionManager {

        private Transaction current;
        private int commits;
        private int rollbacks;

        private static final class Transaction implements SmartTransactionObject {
            private boolean rollbackOnly;

            @Override
            public boolean isRollbackOnly() {
                return rollbackOnly;
            }
        }

        @Override
        protected Object doGetTransaction() {
            return current == null ? new Transaction() : current;
        }

        @Override
        protected boolean isExistingTransaction(Object transaction) {
            return transaction == current;
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
            current = (Transaction) transaction;
        }

        @Override
        protected void doSetRollbackOnly(DefaultTransactionStatus status) {
            ((Transaction) status.getTransaction()).rollbackOnly = true;
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            commits++;
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
            rollbacks++;
        }

        @Override
        protected void doCleanupAfterCompletion(Object transaction) {
            current = null;
        }
    }
}
