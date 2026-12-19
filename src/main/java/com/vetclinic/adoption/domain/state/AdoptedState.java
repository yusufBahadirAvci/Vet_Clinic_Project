package com.vetclinic.adoption.domain.state;

import com.vetclinic.adoption.domain.ListingStatus;

/** Final: the pet has found a home. */
public class AdoptedState implements ListingState {

    @Override
    public ListingStatus status() {
        return ListingStatus.ADOPTED;
    }

    @Override
    public boolean acceptsApplications() {
        return false;
    }
}
