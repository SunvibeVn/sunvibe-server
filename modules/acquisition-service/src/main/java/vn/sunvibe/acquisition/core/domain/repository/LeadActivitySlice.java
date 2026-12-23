package vn.sunvibe.acquisition.core.domain.repository;

import vn.sunvibe.acquisition.core.domain.model.activity.OwnerLeadActivity;

import java.util.List;

/**
 * Some consecutive rows of a lead's History, newest first, and the number of rows of the whole History, both as one
 * read saw them. Lives with the domain repositories because they return it.
 */
public record LeadActivitySlice(List<OwnerLeadActivity> items, long totalElements) {

    public LeadActivitySlice {
        items = List.copyOf(items);
    }
}
