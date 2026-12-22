package vn.sunvibe.property.core.application.service;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;
import vn.sunvibe.property.core.application.exception.PropertyServiceException;
import vn.sunvibe.property.core.domain.model.property.vo.PropertyId;
import vn.sunvibe.property.core.testsupport.InMemoryPropertyDomainRepository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** SV-103 (CORE-09): the read that builds the answer of a create. */
class PropertyFindByIdServiceTest {

    private static final String MISSING = "3f2b8c1e-6d4a-4b7e-9a10-5c8d2e7f4a61";

    /** The id comes from the create itself, so a miss is a server fault (500) with a fixed message, not a 404. */
    @Test
    void execute_missingProperty_isAServiceErrorWithoutTheId() {
        PropertyFindByIdService service = new PropertyFindByIdService(new InMemoryPropertyDomainRepository());

        PropertyServiceException error = assertThrows(PropertyServiceException.class,
                () -> service.execute(PropertyId.of(MISSING)));

        assertEquals("The property could not be read back.", error.getMessage());
    }

    /** The mapper walks lazy collections, so the read holds its own read-only transaction. */
    @Test
    void service_readsInAReadOnlyTransaction() {
        Transactional transactional = PropertyFindByIdService.class.getAnnotation(Transactional.class);

        assertNotNull(transactional);
        assertTrue(transactional.readOnly());
    }
}
