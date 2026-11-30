package com.vetclinic.adoption.domain;

import com.vetclinic.adoption.domain.state.IllegalStateTransitionException;
import com.vetclinic.adoption.domain.state.ListingState;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Function;

/**
 * Transitions a vet may trigger by hand. {@link ListingState#complete()} is missing on purpose: a listing becomes
 * ADOPTED only when an application is approved, because that also transfers the pet.
 */
public enum ListingAction {
    PUBLISH(ListingState::publish),
    RESERVE(ListingState::reserve),
    RELEASE(ListingState::release),
    CLOSE(ListingState::close),
    REOPEN(ListingState::reopen);

    private final Function<ListingState, ListingStatus> transition;

    ListingAction(Function<ListingState, ListingStatus> transition) {
        this.transition = transition;
    }

    /** Next status; throws {@link IllegalStateTransitionException} if the state does not allow it. */
    public ListingStatus applyTo(ListingState state) {
        return transition.apply(state);
    }

    /** Actions the state allows. The state itself is asked, so there is no second transition table. */
    public static List<ListingAction> allowedIn(ListingState state) {
        return Arrays.stream(values()).filter(action -> action.isAllowedIn(state)).toList();
    }

    /** URL segment: "publish", "reserve" ... */
    public String path() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Optional<ListingAction> fromPath(String path) {
        return Arrays.stream(values()).filter(action -> action.path().equals(path)).findFirst();
    }

    private boolean isAllowedIn(ListingState state) {
        try {
            applyTo(state);
            return true;
        } catch (IllegalStateTransitionException e) {
            return false;
        }
    }
}
