package vn.sunvibe.survey.core.presentation.dto.request.checklist;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;
import vn.sunvibe.survey.core.domain.policy.checklist.TemplateV1Rules;

import java.util.List;

/** G8 terms, as sent (survey-checklist spec 7.1). */
@Schema(description = "G8 terms, as sent")
public record ChecklistTermsInput(
        @JsonProperty(required = true)
        ChecklistTermsCommonInput common,
        @JsonProperty(required = true)
        @Size(max = TemplateV1Rules.MAX_SPACES)
        List<ChecklistTermsSpaceInput> spaces) {

    /** Survey data may be private: never print it. */
    @Override
    public String toString() {
        return "ChecklistTermsInput[hidden]";
    }
}
