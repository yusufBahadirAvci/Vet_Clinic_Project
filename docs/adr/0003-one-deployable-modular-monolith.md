# ADR 0003: One deployable (modular monolith) instead of microservices

- **Status:** Accepted
- **Date:** 2026-12-20 (records the structure chosen in tasks Y1 and C2)

## Context
The system has four areas of responsibility: identity and login, clinic care (pets and vaccinations),
adoption, and notifications. Approving an adoption application must, in one step, find or create the
owner, move the pet to that owner, mark the listing as adopted and reject the other pending applications
(FR-23). The clinic has little traffic, and the team is two students.

## Decision
Build one Spring Boot application with one PostgreSQL database, organised by feature
(`auth`, `user`, `pet`, `vaccination`, `adoption`, `notification`) and layered inside each feature
(Controller, Service, Repository). Modules talk to the notification module only through
`NotificationService` and application events (`VaccineDueEvent`, `PetAdoptedEvent`,
`ApplicationRejectedEvent`), never through its classes directly.

## Consequences
- **Good:** the approval runs in one database transaction with a row lock on the listing, so it is all or
  nothing. With separate services the same step would need a saga with compensating actions.
- **Good:** one command (`docker compose up --build`) starts everything; tests run one application
  against one database container.
- **Bad:** modules cannot be deployed or scaled on their own, and a crash affects the whole site.
- **Bad:** the module boundaries are kept by convention and code review, not by the network.
- **Next step if needed:** notification is the easiest module to move into its own service, because it
  already works after the commit, in the background, and is reached only through events and one service.
