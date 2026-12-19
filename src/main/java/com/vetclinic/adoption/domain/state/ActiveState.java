package com.vetclinic.adoption.domain.state;

import com.vetclinic.adoption.domain.ListingStatus;

/** Public and open for applications. RESERVED is optional before ADOPTED (docs/decisions.md, decision 7). */
public class ActiveState implements ListingState {

    @Override
    public ListingStatus status() {
        return ListingStatus.ACTIVE;
    }

    @Override
    public boolean acceptsApplications() {
        return true;
    }

    @Override
    public ListingStatus reserve() {
        return ListingStatus.RESERVED;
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
