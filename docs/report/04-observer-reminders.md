# 4. Vaccination reminders and events (Observer)

> Author: Ceylin (C7) · Related: `docs/requirements.md` (FR-24, FR-25, FR-26), `docs/uml/adoption-activity.puml`

## 4.1 Problem

When a vaccination is due soon the owner should hear about it, and when an adoption is approved or rejected the
applicant should be told. The code that notices the situation (a job, an approval) should not know how, or to whom, a
message is sent.

## 4.2 Design

The application uses Spring's event mechanism as the Observer pattern: a publisher announces a fact with an event
object and any number of listeners react.

| Publisher | Event | Listener | Reaction |
|---|---|---|---|
| `VaccineReminderJob` | `VaccineDueEvent(vaccinationId)` | `VaccineReminderListener` (`@EventListener`) | Reminder to the pet's owner |
| `AdoptionService` (task Y6) | `PetAdoptedEvent`, `ApplicationRejectedEvent` | `AdoptionNotificationListener` (`@TransactionalEventListener(AFTER_COMMIT)`) | Welcome message to the new owner, polite refusal to the others |

The job never sends anything. It selects what is due and announces it. Adding another reaction (for example a message
to the clinic) means adding another listener; the job does not change.

## 4.3 The reminder job

- `VaccineReminderJob.run()` asks `VaccineReminderRepository.findIdsToRemind(today, today + 7)` for vaccinations with the following properties, then publishes one `VaccineDueEvent` per id:
  - the next due date is within the next 7 days;
  - no reminder was sent yet (`reminder_sent_at IS NULL`);
  - the pet has an active owner;
  - the record is the **latest** dose of that vaccine for that pet (older doses count as finished).
- It runs every day at 09:00 Istanbul time (`@Scheduled(cron = "0 0 9 * * *", zone = "Europe/Istanbul")`). The property `vetclinic.reminders.enabled=false` switches the schedule off (tests, dev and docker profiles; see the README).
- A veterinarian can start the same method by hand with `POST /vet/reminders/run` for the demo. The page shows how many reminders were queued ("2 reminders are being sent", "No reminders are due.").
- Dates come from the injected `Clock`, never from `LocalDate.now()`.

## 4.4 One reminder per dose, even with overlapping runs

`VaccineReminderListener` first **claims** the reminder with one atomic `UPDATE` that sets `reminder_sent_at`. The update
only succeeds if the dose is still unreminded, still the latest, and still due in the window. If the job and the manual
button run at the same moment, only one of them wins the claim and queues a message. If the message cannot be sent
later (the send fails or the queue is full) the claim is released, so the next run tries again. Any error is logged
(masked) and swallowed so the other reminders still go out. The message itself is handed to
`AsyncNotificationDispatcher`, so neither the job nor the veterinarian's web request waits for the mail server.

## 4.5 Adoption notifications

`AdoptionNotificationListener` listens with `@TransactionalEventListener(phase = AFTER_COMMIT)`: nothing is sent if the
approval is rolled back. Because the SMS sender writes to `sms_outbox`, the listener runs in a new transaction
(`@Transactional(propagation = REQUIRES_NEW)`); without it the write after commit would be lost (CLAUDE.md rule 12).
`MessageTemplates` holds the texts; `newOwnerCreated = true` adds how to log in for the first time. The events and
the listener exist; the code that publishes them (ownership transfer) is task Y6.

## 4.6 Tests

`VaccineReminderJobTest` (a dose 7 days ahead is chosen, 8 days is not, an already reminded one is not, an old dose is
not, an ownerless pet is not), `VaccineReminderListenerTest`, `VaccineReminderConcurrencyIT` (two overlapping runs send
one message), `VaccineReminderControllerTest`, `AdoptionNotificationListenerTest`, `AdoptionNotificationListenerIT`
(a message is sent after commit and none after a rollback).
