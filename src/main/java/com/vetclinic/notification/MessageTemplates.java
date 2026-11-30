package com.vetclinic.notification;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.regex.Pattern;

/** All e-mail and SMS texts of the application's event listeners in one place. */
@Component
public class MessageTemplates {

    /** "05 Dec 2026"; the locale is fixed so the text is the same on every machine (CLAUDE.md rule 15). */
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH);

    static final int MAX_SUBJECT_LENGTH = 100;
    static final int MAX_VALUE_LENGTH = 100;

    /** Control characters (CR, LF, tab, NUL ...), invisible format characters and Unicode line separators. */
    private static final Pattern UNSAFE = Pattern.compile("[\\p{Cc}\\p{Cf}\\u2028\\u2029]+");

    public record Message(String subject, String body) {}

    private final String baseUrl;

    public MessageTemplates(@Value("${vetclinic.app.base-url:http://localhost:8080}") String baseUrl) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    }

    public Message vaccineReminder(String petName, String vaccineName, LocalDate dueDate) {
        String pet = clean(petName, MAX_VALUE_LENGTH, "your pet");
        String vaccine = clean(vaccineName, MAX_VALUE_LENGTH, "a");
        return new Message(subject("Vaccination reminder for " + pet),
                pet + "'s " + vaccine + " vaccination is due on " + DATE.format(dueDate)
                        + ". Please contact the clinic to book an appointment.");
    }

    public Message petAdopted(String petName, boolean newOwnerCreated) {
        String pet = clean(petName, MAX_VALUE_LENGTH, "Your pet");
        String body = "Congratulations! " + pet + " is now yours. You can see the vaccination card at "
                + baseUrl + "/login";
        if (newOwnerCreated) {
            body += "\nWe created an account for you. To log in, enter your e-mail address or phone number on that"
                    + " page. We will send you a 6-digit code; enter it to sign in. No password is needed.";
        }
        return new Message(subject(pet + " is now yours"), body);
    }

    /**
     * The applicant is a visitor and the address is whatever they typed, so nothing the visitor typed (name,
     * message, contact) is put into the text: the greeting is fixed. Only the pet's name, set by the clinic, is used.
     */
    public Message applicationRejected(String petName) {
        String pet = clean(petName, MAX_VALUE_LENGTH, "our pet");
        return new Message(subject("Your adoption application for " + pet),
                "Hello,\nthank you for your interest in adopting " + pet
                        + ". We are sorry, but we could not approve your application this time. We truly appreciate"
                        + " your kindness, and you are welcome to look at our other pets at " + baseUrl + "/adoptions");
    }

    /** A subject is one short line: control characters are gone and it is cut to {@link #MAX_SUBJECT_LENGTH}. */
    private static String subject(String text) {
        return clean(text, MAX_SUBJECT_LENGTH, "");
    }

    /**
     * Makes a stored value safe to put into a message: line breaks, other control characters and invisible format
     * characters (for example text-direction overrides) become a space, runs of spaces collapse, and the result is
     * cut to {@code maxLength}. Returns {@code fallback} when nothing is left.
     */
    static String clean(String value, int maxLength, String fallback) {
        if (value == null) {
            return fallback;
        }
        String text = UNSAFE.matcher(value).replaceAll(" ").replaceAll(" {2,}", " ").strip();
        if (text.length() > maxLength) {
            text = text.substring(0, maxLength).stripTrailing();
        }
        return text.isEmpty() ? fallback : text;
    }
}
