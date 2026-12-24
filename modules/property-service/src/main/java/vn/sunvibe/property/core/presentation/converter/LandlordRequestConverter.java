package vn.sunvibe.property.core.presentation.converter;

import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.application.command.LandlordEvidenceCommand;
import vn.sunvibe.property.core.presentation.dto.request.landlord.LandlordEvidenceRequest;

/** The bodies of the landlord commands as commands (property-create paper-owner spec 7.1). */
@Component
public class LandlordRequestConverter {

    public LandlordEvidenceCommand toCommand(LandlordEvidenceRequest request) {
        return new LandlordEvidenceCommand(request.fullName(), request.phone(), request.documentType(), request.documentDate(),
                request.fileReference(), request.expectedVersion());
    }
}
