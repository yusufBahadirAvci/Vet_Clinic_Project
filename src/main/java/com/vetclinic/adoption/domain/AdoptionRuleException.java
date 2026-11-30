package com.vetclinic.adoption.domain;

/**
 * An adoption rule does not allow the requested operation. The message is user-facing: controllers show it as a
 * flash message, so it must never contain contact details.
 */
public class AdoptionRuleException extends RuntimeException {

    public AdoptionRuleException(String message) {
        super(message);
    }
}
