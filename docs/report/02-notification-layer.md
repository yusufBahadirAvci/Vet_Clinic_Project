# 2. Notification layer (Strategy + Factory)

> Author: Ceylin (C7) · Related: `docs/requirements.md` (FR-03, FR-17, NFR-11), `docs/uml/class-notification.puml`

## 2.1 Problem

The application sends the same kind of message (a login code, a reminder, an adoption result) through different
channels. The clinic needs e-mail now; real SMS needs a paid provider and an approved sender name, so for the course
SMS is simulated. The rest of the code must not care which channel is used, and a new channel must not mean editing old classes.

## 2.2 Design

```
NotificationSender  (interface: channel(), send(destination, subject, body))
   ├── EmailSender        JavaMailSender, plain text + simple HTML, from "VetClinic <noreply@vetclinic.local>"
   └── MockSmsSender      writes the text to the sms_outbox table
NotificationSenderFactory   builds a Channel -> sender map from every NotificationSender bean Spring injects
NotificationService         the only entry point: notifyUser(...) and notifyContact(...)
AsyncNotificationDispatcher sends in the background, after commit
```

- **Strategy:** `NotificationSender` is the strategy interface and `EmailSender` / `MockSmsSender` are interchangeable implementations.
- **Factory:** `NotificationSenderFactory` receives `List<NotificationSender>` from Spring and fills an `EnumMap`. A second sender for the same channel makes the application fail at start-up instead of picking one silently.
- **Extension:** a real provider is one new `@Component` class (for example a `NetgsmSmsSender`) that returns `Channel.SMS`, plus removing or replacing the mock. No other class changes (NFR-11).
- **One entry point:** `NotificationService` is the only code that calls senders, and `JavaMailSender` is used nowhere else (CLAUDE.md rule 8). `notifyUser` sends an e-mail if the user has one and an SMS otherwise; `notifyContact` chooses by looking at the normalized contact.

## 2.3 Sending in the background

`AsyncNotificationDispatcher` wraps `NotificationService`:

- The send runs **after the surrounding transaction commits**, so a message is never sent for data that was rolled back.
- It runs on a **separate thread**, so the web response does not wait for the mail server. This also matters for security: for an unknown contact nothing is sent at all, and a visible delay would reveal that the account exists.
- E-mail and SMS use **separate executors**, so a stuck mail server cannot delay an SMS.
- If a send fails or the queue is full, the failure is logged with the **masked** contact and the exception class only (mail exceptions list the recipient addresses). A caller can give an `onFailure` callback; the reminder listener uses it to release the reminder so the next run tries again.
- A failed e-mail is **tried again** before it counts as failed: `RetryingNotificationSender` (Decorator) wraps `EmailSender` and makes up to 3 tries, waiting 1 s and then 2 s. Together with the 5 second SMTP timeout this keeps a short mail server outage from losing a login code (task C8, ADR 0004, `docs/architecture.md` section 6).

## 2.4 Mock SMS and the demo

`MockSmsSender` stores the text in `sms_outbox` and logs only a masked number. A veterinarian can see the last 50 messages
on `/vet/sms-outbox`; during the demo this is where a phone login code is read. Mailpit shows the e-mails.

## 2.5 Message texts

All e-mail and SMS texts of the event listeners are in `notification.MessageTemplates`. It removes control characters
from values such as pet names before they are put in a subject or body, so a name cannot add header lines or hidden text.

## 2.6 Tests

`NotificationSenderFactoryTest` (both channels return the right class, duplicate channel fails), `NotificationServiceTest`,
`EmailSenderTest`, `MockSmsSenderTest` (a row is written), `SmsOutboxServiceTest`, `AsyncNotificationDispatcherTest`,
`MessageTemplatesTest`, `SmsOutboxControllerTest`.
