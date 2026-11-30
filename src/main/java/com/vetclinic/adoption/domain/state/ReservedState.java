package com.vetclinic.adoption.domain.state;

import com.vetclinic.adoption.domain.ListingStatus;

/** Public, but an interview is in progress. */
public class ReservedState implements ListingState {

    @Override
    public ListingStatus status() {
        return ListingStatus.RESERVED;
    }

    @Override
    public boolean acceptsApplications() {
        return false;
    }

    @Override
    public ListingStatus release() {
        return ListingStatus.ACTIVE;
    }

    @Override
    public ListingStatus complete() {
        return ListingStatus.ADOPTED;
    }

    @Override
    public ListingStatus close() {
        return ListingStatus.CLOSED;
    }
}
