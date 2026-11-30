package com.vetclinic.adoption.domain.state;

import com.vetclinic.adoption.domain.ListingStatus;

/** Being prepared; not public. */
public class DraftState implements ListingState {

    @Override
    public ListingStatus status() {
        return ListingStatus.DRAFT;
    }

    @Override
    public boolean acceptsApplications() {
        return false;
    }

    @Override
    public ListingStatus publish() {
        return ListingStatus.ACTIVE;
    }
}
