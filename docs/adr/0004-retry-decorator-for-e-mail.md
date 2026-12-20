# ADR 0004: Retry decorator for sending e-mail

- **Status:** Accepted
- **Date:** 2026-12-20 (task C8)

## Context
Login codes, vaccination reminders and adoption results are sent by e-mail through an external SMTP
server. The send already had a 5 second timeout and runs on its own thread pool after the transaction
commits, so a slow mail server never blocks a page. But each message was tried only once. If the mail
server was unavailable for a few seconds (for example during a restart), the message was lost:
a user waiting for a login code had to wait for the 60 second cooldown and ask again, and a reminder
was only tried again on the next daily run. See the quality attribute scenario in `docs/architecture.md`.

## Decision
Add `RetryingNotificationSender`, a decorator that implements `NotificationSender`, wraps another sender
and tries a failed send again: up to 3 tries in total, waiting 1 second and then 2 seconds. It logs only
the exception class and the masked address. `NotificationSenderConfig` wraps `EmailSender` in it, so
`NotificationSenderFactory` still has exactly one sender per channel. The values are settings
(`vetclinic.notification.retry.*`); the integration tests use one try because no mail server runs there.
We wrote the loop ourselves instead of adding Spring Retry or Resilience4j, because the project rules
ask to avoid new dependencies and the logic is about thirty lines.

## Consequences
- **Good:** short mail server outages no longer lose messages, without any change to `EmailSender`'s
  sending code (open/closed principle). A real SMS provider can be wrapped the same way.
- **Good:** the retry logic is tested on its own with a fake sleeper, so the tests do not wait.
- **Bad:** when the mail server does not answer at all, one e-mail keeps a sender thread busy for about
  18 seconds (3 tries x 5 s connection timeout + 3 s waiting). The 5 s limits apply to each connect, read and
  write, so a server that answers very slowly at every step can keep it busy longer. The e-mail pool has 2 to 4 threads and a queue of 200, and SMS
  has its own pool, so other channels are not affected.
- **Bad:** a longer outage still loses the message. A circuit breaker or a persistent outbox would be the
  next step if the clinic had to guarantee delivery.
- **Bad:** every failure is retried, including permanent ones such as a rejected address. This costs about
  3 seconds and two extra log lines, and it is rare because addresses are normalized before they are stored.
