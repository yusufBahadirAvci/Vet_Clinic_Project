package com.vetclinic.notification;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class MessageTemplatesTest {

    private final MessageTemplates templates = new MessageTemplates("http://localhost:8080/");

    @Test
    void theRejectionHasAFixedGreetingAndNoVisitorText() {
        MessageTemplates.Message message = templates.applicationRejected("Pamuk");

        assertThat(message.body()).startsWith("Hello,\n").contains("adopting Pamuk")
                .contains("http://localhost:8080/adoptions");
        assertThat(message.subject()).isEqualTo("Your adoption application for Pamuk");
    }

    @Test
    void lineBreaksAndControlCharactersNeverReachTheSubject() {
        String evil = "Pamuk\r\nBcc: evil@example.com\u0000‮ x";

        for (MessageTemplates.Message message : new MessageTemplates.Message[] {
                templates.vaccineReminder(evil, "Rabies", LocalDate.of(2026, 12, 5)),
                templates.petAdopted(evil, false),
                templates.applicationRejected(evil)}) {
            assertThat(message.subject()).doesNotContainPattern("[\\p{Cc}\\p{Cf}\\u2028\\u2029]");
            assertThat(message.subject()).contains("Pamuk Bcc: evil@example.com x");
        }
    }

    @Test
    void aVeryLongNameIsCutAndTheSubjectStaysShort() {
        String longName = "A".repeat(5000);

        MessageTemplates.Message message = templates.vaccineReminder(longName, "R".repeat(5000),
                LocalDate.of(2026, 12, 5));

        assertThat(message.subject().length()).isLessThanOrEqualTo(MessageTemplates.MAX_SUBJECT_LENGTH);
        assertThat(message.body().length()).isLessThan(400);
    }

    @Test
    void aMissingNameFallsBackToAPlainWord() {
        assertThat(templates.vaccineReminder(" \n ", null, LocalDate.of(2026, 12, 5)).subject())
                .isEqualTo("Vaccination reminder for your pet");
    }

    @Test
    void theDueDateIsInEnglish() {
        assertThat(templates.vaccineReminder("Pamuk", "Rabies", LocalDate.of(2026, 9, 5)).body())
                .contains("05 Sep 2026");
    }
}
