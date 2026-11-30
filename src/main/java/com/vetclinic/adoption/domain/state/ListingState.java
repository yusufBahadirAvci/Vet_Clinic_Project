package com.vetclinic.adoption.domain.state;

import com.vetclinic.adoption.domain.ListingStatus;

/**
 * State pattern for adoption listings (docs/uml/adoption-state.puml). Each operation returns the next status and has
 * no side effects. Every operation is invalid by default; a state overrides only its valid transitions.
 */
public interface ListingState {

    ListingStatus status();

    /** True only while visitors may apply. */
    boolean acceptsApplications();

    default ListingStatus publish() {
        throw new IllegalStateTransitionException(status(), "published");
    }

    default ListingStatus reserve() {
        throw new IllegalStateTransitionException(status(), "reserved");
    }

    default ListingStatus release() {
        throw new IllegalStateTransitionException(status(), "put back online");
    }

    default ListingStatus complete() {
        throw new IllegalStateTransitionException(status(), "completed");
    }

    default ListingStatus close() {
        throw new IllegalStateTransitionException(status(), "closed");
    }

    default ListingStatus reopen() {
        throw new IllegalStateTransitionException(status(), "reopened");
    }
}
