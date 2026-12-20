# ADR 0002: Server-side sessions instead of JWT

- **Status:** Accepted
- **Date:** 2026-10-30 (decided in task C1, written in this format on 2026-12-20)

## Context
All pages are rendered on the server with Thymeleaf. There is no separate JavaScript client or mobile app
that would need a token. A veterinarian may deactivate an owner, and that owner must lose access at once.

## Decision
Use Spring Security's session-based login. After a successful code check the session ID is renewed
(protection against session fixation). The cookie is `HttpOnly` and `SameSite=Lax`, the session expires
after 30 minutes without activity, and CSRF protection stays on for every form.

## Consequences
- **Good:** simple to build and test; CSRF protection comes with Spring Security.
- **Good:** a session can be ended on the server. A deactivated user is logged out on the next request,
  which a signed JWT could not do without an extra block list.
- **Bad:** the session lives in the memory of one application instance. Running several instances would
  need sticky sessions or a shared session store (for example Spring Session with the database).
- **Bad:** a future mobile app would need a separate token-based API.
