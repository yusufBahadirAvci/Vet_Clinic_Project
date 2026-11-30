package com.vetclinic.adoption.domain.state;

import com.vetclinic.adoption.domain.AdoptionListing;
import com.vetclinic.adoption.domain.ListingAction;
import com.vetclinic.adoption.domain.ListingStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Stream;

import static com.vetclinic.adoption.domain.ListingStatus.ACTIVE;
import static com.vetclinic.adoption.domain.ListingStatus.ADOPTED;
import static com.vetclinic.adoption.domain.ListingStatus.CLOSED;
import static com.vetclinic.adoption.domain.ListingStatus.DRAFT;
import static com.vetclinic.adoption.domain.ListingStatus.RESERVED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The whole transition matrix: 5 states × 6 operations (docs/uml/adoption-state.puml). */
class ListingStateTest {

    private static final Map<String, Function<ListingState, ListingStatus>> OPERATIONS = new LinkedHashMap<>();

    static {
        OPERATIONS.put("publish", ListingState::publish);
        OPERATIONS.put("reserve", ListingState::reserve);
        OPERATIONS.put("release", ListingState::release);
        OPERATIONS.put("complete", ListingState::complete);
        OPERATIONS.put("close", ListingState::close);
        OPERATIONS.put("reopen", ListingState::reopen);
    }

    /** Everything that is not listed here must throw. */
    private static final Map<String, ListingStatus> VALID = Map.of(
            "DRAFT.publish", ACTIVE,
            "ACTIVE.reserve", RESERVED,
            "ACTIVE.complete", ADOPTED,
            "ACTIVE.close", CLOSED,
            "RESERVED.release", ACTIVE,
            "RESERVED.complete", ADOPTED,
            "RESERVED.close", CLOSED,
            "CLOSED.reopen", DRAFT);

    static Stream<Arguments> matrix() {
        List<Arguments> cases = new ArrayList<>();
        for (ListingStatus from : ListingStatus.values()) {
            for (String operation : OPERATIONS.keySet()) {
                cases.add(Arguments.of(from, operation, VALID.get(from + "." + operation)));
            }
        }
        return cases.stream();
    }

    @Test
    void theMatrixIsComplete() {
        assertThat(matrix()).hasSize(30);
    }

    @ParameterizedTest(name = "{0}.{1}() -> {2}")
    @MethodSource("matrix")
    void transition(ListingStatus from, String operation, ListingStatus expected) {
        ListingState state = stateOf(from);

        if (expected != null) {
            assertThat(OPERATIONS.get(operation).apply(state)).isEqualTo(expected);
        } else {
            assertThatThrownBy(() -> OPERATIONS.get(operation).apply(state))
                    .isInstanceOf(IllegalStateTransitionException.class)
                    .hasMessageStartingWith("A listing with status ")
                    .hasMessageContaining(" cannot be ");
        }
    }

    @ParameterizedTest
    @EnumSource(ListingStatus.class)
    void stateObjectBelongsToTheStatusAndOnlyActiveAcceptsApplications(ListingStatus status) {
        assertThat(stateOf(status).status()).isEqualTo(status);
        assertThat(stateOf(status).acceptsApplications()).isEqualTo(status == ACTIVE);
    }

    @Test
    void errorMessageNamesTheStatusAndTheOperation() {
        assertThatThrownBy(() -> stateOf(ADOPTED).publish())
                .hasMessage("A listing with status Adopted cannot be published.");
    }

    @Test
    void buttonsAreExactlyTheAllowedManualTransitions() {
        assertThat(ListingAction.allowedIn(stateOf(DRAFT))).containsExactly(ListingAction.PUBLISH);
        assertThat(ListingAction.allowedIn(stateOf(ACTIVE)))
                .containsExactly(ListingAction.RESERVE, ListingAction.CLOSE);
        assertThat(ListingAction.allowedIn(stateOf(RESERVED)))
                .containsExactly(ListingAction.RELEASE, ListingAction.CLOSE);
        assertThat(ListingAction.allowedIn(stateOf(ADOPTED))).isEmpty();
        assertThat(ListingAction.allowedIn(stateOf(CLOSED))).containsExactly(ListingAction.REOPEN);
    }

    @Test
    void completeIsNotAManualAction() {
        assertThat(ListingAction.fromPath("complete")).isEmpty();
        assertThat(ListingAction.fromPath("close")).contains(ListingAction.CLOSE);
    }

    private static ListingState stateOf(ListingStatus status) {
        AdoptionListing listing = new AdoptionListing();
        listing.setStatus(status);
        return listing.state();
    }
}
