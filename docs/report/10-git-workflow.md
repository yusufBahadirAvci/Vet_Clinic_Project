# 10. Git workflow and teamwork

> Author: Yusuf (Y7) · Related: `CLAUDE.md` (Git, cross-team contracts), `docs/TASKS.md`, `docs/decisions.md`, `.github/workflows/ci.yml`

## 10.1 Problem

Two people (Ceylin and Yusuf) wrote one application in seven phases. Each phase had two tasks that ran at the same
time, and often touched the same packages. The workflow had to stop broken code from reaching `main`, make every
change reviewed by the other person, and avoid merge conflicts and "waiting for the other one".

## 10.2 Branches

- `main` is protected: nobody pushes to it directly.
- Every task gets its own branch from an up-to-date `main`: `feature/<task-code>-<short-name>`, for example
  `feature/y2-schema-entities-seed`, `feature/c3-notification-otp-login`, `feature/y6-adoption-approval`. Small
  fixes use `fix/<short-name>` (`fix/pet-photo-url`, `fix/otp-code-paste`).
- The task code in the name links the branch to its section in `docs/TASKS.md`, so a reviewer knows which
  requirements to check.
- When `main` moved during a task, `main` was merged into the branch and the tests were run again before review.
- Merged branches were deleted afterwards.

## 10.3 Pull request, review and required CI

Every change reached `main` through a pull request (more than 20 PRs, starting with #1 on 30 October 2026; see the
screenshot below):

1. The author runs `./mvnw verify` locally (Docker running, Testcontainers) and opens the PR.
2. **CI** (`.github/workflows/ci.yml`) runs on every push and pull request: Ubuntu, Temurin 21 with the Maven cache,
   `./mvnw -B verify`. Unit, MockMvc and Testcontainers integration tests run, and JaCoCo writes the coverage report
   (decision 17). A red build blocks the merge.
3. **The other team member reviews and approves.** Review comments were fixed on the same branch. Some led to a
   decision record, for example the JaCoCo plugin was agreed in the review of PR #15.
4. The PR is merged only when it is approved and CI is green. Then both pull `main`.

![Closed pull requests on GitHub, each marked Approved, most with 2/2 checks passed](images/pr-history.jpg)

*The PR history on GitHub. Each row shows the author and "Approved" (the other team member's review); from PR #4 on,
the checks column shows the CI result (2/2 passed). The first PRs (#1–#3, #5) show no checks: CI was added by task C2 in
PR #4. Ceylin's PRs are marked "Collaborator" and Yusuf's "Owner",
because the repository is under Yusuf's account.*

**A phase starts only when both tasks of the previous phase are merged** (`CLAUDE.md`). Everybody then starts from the
same `main`, and a phase never builds on code that might still change in review.

| Phase | Ceylin | Yusuf |
|---|---|---|
| 1 | C1 requirements and behaviour diagrams | Y1 structure diagrams |
| 2 | C2 layout, security skeleton, common helpers, CI | Y2 schema, entities, seed, test setup, Docker |
| 3 | C3 notification layer and OTP login | Y3 vet panel: owner and pet management |
| 4 | C4 owner portal and vaccination card | Y4 vaccine catalog and vaccination records |
| 5 | C5 security hardening | Y5 adoption: listings, State pattern, public pages, applications |
| 6 | C6 vaccination reminders and event listeners | Y6 application approval and ownership transfer |
| 7 | C7 tests, README, demo script, report sections | Y7 final Docker, UI polish, report sections, slides |

## 10.4 Decision records

`docs/decisions.md` records every choice that is not obvious from the code or that changes a shared rule: the Spring
Boot version (1), English everywhere (2, 3), the locale rule (5), "approval also from ACTIVE" (7), the CHECK constraints
(9), the shared Testcontainers bean (10), one `Channel` enum (11), the latest-dose rule (12), the in-memory OTP limits
(15), the adoption rules (16, 18) and JaCoCo (17). Each entry has a date, the decision and the reason.

The file has two purposes. During development a reviewer can point to an entry instead of discussing the same
question again. In the report each design choice already has its reasoning written down. `CLAUDE.md` adds that a
rule in it may only be changed after asking the other team member.

## 10.5 How two people avoided conflicts

- **Package by feature.** Most packages have one main author (`auth`, `notification` and `common` for Ceylin;
  `user`, `vaccination` and `adoption` for Yusuf). Where both work in one package, they write separate classes: in
  `pet`, the vet's pet management (`PetController`, `PetService`) is Yusuf's and the owner portal
  (`OwnerPortalController`, `PetProfileFacade`) is Ceylin's. So most PRs never touch the same file.
- **Contracts first.** The signatures used across tasks are written in `CLAUDE.md` before either side is implemented:
  `ContactNormalizer`, `AgeFormatter`, `VaccinationStatusCalculator`, `CurrentUserService`, `SessionLoginService`,
  `NotificationService`, and the event records `PetAdoptedEvent`, `ApplicationRejectedEvent`, `VaccineDueEvent`. The
  adoption event records went into `adoption.event` in the first commit of Y5, so Ceylin could write the listeners
  (C6) in parallel with the approval (Y6). The two sides meet only at the event, which also keeps the modules
  loosely coupled (chapter 4).
- **Shared files have one owner.** The single migration `V1__init.sql` and the seed belong to Y2. Merged migrations are
  never edited (Flyway checksums would fail), so a schema change is always a new file and never a conflict in an old one.
  Diagrams have an owner too: the Y1 diagrams are Yusuf's, the C1 diagrams Ceylin's.
- **Small, single-task PRs** that are merged quickly, so branches do not drift far from `main`.
- **Same environment for both.** `docker compose up -d db mailpit` gives both developers the same database and mail
  server. `.mvn/jvm.config` fixes the locale, so a test cannot pass on one machine and fail on the other because of
  the Turkish `I`/`ı`.
- **One rules file read by both people and the AI assistant.** `CLAUDE.md` lists the layers, time, contact, logging and
  transaction rules, so code written in different branches follows the same conventions.
