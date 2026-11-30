package com.vetclinic.adoption.domain.state;

import com.vetclinic.adoption.domain.ListingStatus;

/** Taken offline; must be reopened to DRAFT before it can be published again. */
public class ClosedState implements ListingState {

    @Override
    public ListingStatus status() {
        return ListingStatus.CLOSED;
    }

    @Override
    public boolean acceptsApplications() {
        return false;
    }

    @Override
    public ListingStatus reopen() {
        return ListingStatus.DRAFT;
    }
}
