package com.vetclinic.adoption.domain.state;

import com.vetclinic.adoption.domain.AdoptionRuleException;
import com.vetclinic.adoption.domain.ListingStatus;
import com.vetclinic.common.web.EnumLabels;

/** The operation is not possible in the listing's current state. */
public class IllegalStateTransitionException extends AdoptionRuleException {

    public IllegalStateTransitionException(ListingStatus from, String operation) {
        super("A listing with status " + EnumLabels.of(from) + " cannot be " + operation + ".");
    }
}
