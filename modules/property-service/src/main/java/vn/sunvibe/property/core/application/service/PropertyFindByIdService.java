package vn.sunvibe.property.core.application.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.sunvibe.property.core.application.exception.PropertyServiceException;
import vn.sunvibe.property.core.application.usecase.PropertyFindByIdUseCase;
import vn.sunvibe.property.core.domain.model.property.Property;
import vn.sunvibe.property.core.domain.model.property.vo.PropertyId;
import vn.sunvibe.property.core.domain.repository.PropertyDomainRepository;

/** Reads back the property a create has just stored, so a miss is a server fault, never the caller's. */
@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class PropertyFindByIdService implements PropertyFindByIdUseCase {

    private final PropertyDomainRepository propertyDomainRepository;

    @Override
    public Property execute(PropertyId propertyId) {
        return propertyDomainRepository.findById(propertyId)
                .orElseThrow(() -> new PropertyServiceException("The property could not be read back."));
    }
}
