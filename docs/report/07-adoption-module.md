# 7. Adoption module

> Author: Yusuf (Y7) · Related: `docs/requirements.md` (FR-18…FR-24), `docs/uml/adoption-state.puml`, `docs/uml/adoption-activity.puml`, `docs/decisions.md` (decisions 7, 16, 18)

## 7.1 Problem

Visitors browse pets without an owner and apply. A veterinarian publishes listings, reads the applications and
approves one of them. Approval is the risky step. It creates or finds an owner account, gives that owner the pet,
closes the listing and answers every other applicant. All of this must happen completely or not at all, and
parallel clicks must not give one pet to two people.

## 7.2 Listing lifecycle

![Adoption listing states](../uml/png/adoption-state.png)

| Step | Who | What happens |
|---|---|---|
| Create | Vet (`/vet/adoptions/new?petId=…`) | Only for a pet **without an owner and without a listing** (`requireListablePet`). The listing starts as `DRAFT`. |
| Publish | Vet | `DRAFT → ACTIVE`. The pet must still have no owner. The listing becomes public on `/adoptions` and on the home page (latest three). |
| Apply | Visitor (`POST /adoptions/{id}/apply`) | Only while `ACTIVE`. Name, e-mail and/or phone, optional message and privacy consent. The visitor is redirected to `/adoptions/application-received`. |
| Reserve / release | Vet | Optional interview step: `ACTIVE ⇄ RESERVED`. A reserved listing stays public with an "interview in progress" badge and takes no new applications. |
| Approve | Vet | `ACTIVE` or `RESERVED → ADOPTED` (decision 7), see 7.3. |
| Reject | Vet | One application becomes `REJECTED`; the listing does not change. |
| Close / reopen | Vet | `ACTIVE` or `RESERVED → CLOSED` rejects every pending application. `CLOSED → DRAFT` lets the vet prepare it again. |

Visibility: `DRAFT` and `CLOSED` listings are hidden from visitors (their address gives 404); `ACTIVE`, `RESERVED` and
`ADOPTED` are visible (`PublicAdoptionService.VISIBLE`). An adopted listing shows "This friend has found a home".
`ADOPTED` and `CLOSED` listings cannot be edited.

The visitor list can be filtered by species, gender and age group (`AgeGroup`: under 1, 1–3, 3–8 and 8+ years; lower
bound included, today from the `Clock`).

### Duplicate applications

A second **pending** application on the same listing with the same normalized e-mail **or** the same normalized phone
is refused as a field error. After a rejection the visitor may apply again (decision 16). Both contacts go through
`ContactNormalizer`, so `0555 987 65 43` and `+905559876543` count as the same phone.

## 7.3 Approval in one transaction

`AdoptionService.approve(listingId, applicationId)` is one `@Transactional` method:

1. **Lock the listing row** (`findByIdForUpdate`, `PESSIMISTIC_WRITE`). Two approvals, or an approval and a rejection,
   on the same listing now run one after the other. The second one sees the result of the first.
2. **Load the application** with `findByIdAndListingId`. An application of another listing gives 404, so a crafted
   URL cannot approve it. It must be `PENDING`.
3. **Ask the State object:** `listing.state().complete()` throws unless the listing is `ACTIVE` or `RESERVED`.
4. The pet must still have no owner.
5. **Find or create the new owner** (7.4).
6. `pet.owner = owner`, listing status `ADOPTED`, `updated_at` and `decided_at` from the `Clock`, application `APPROVED`.
7. Publish `PetAdoptedEvent`, then reject every other pending application of the listing and publish one
   `ApplicationRejectedEvent` for each.

Any rule violation throws an `AdoptionRuleException` (a user-facing message shown as a flash message), so Spring rolls
back the whole transaction: no owner is created, the pet does not move, and no event reaches a listener. The vaccination
history stays attached to the pet, because the pet row itself is not copied, only its `owner_id` changes (FR-23). After
approval the vet is sent to the new owner's page.

The same row lock is used by `apply`, `update` and `transition`. For example, a visitor cannot apply while the listing
is being closed, and two parallel submits of the same contact cannot both pass the duplicate check
(`AdoptionConcurrencyIT`).

## 7.4 Contact matching rules

| Situation | Result |
|---|---|
| A user has the applicant's **e-mail** | That user is the new owner. |
| No e-mail match, a user has the applicant's **phone** | That user is the new owner. |
| E-mail of one user and phone of another | The e-mail owner wins; neither account is changed. |
| The matched user is a **VET** | Stopped: "This contact belongs to a staff account." |
| The matched user is an **inactive OWNER** | Stopped: "This owner account is deactivated. Reactivate it first." It is not reactivated automatically. |
| **No match** | A new `OWNER` with the applicant's name and contacts and `kvkk_consent_at` from the `Clock`. |
| A parallel request registers one of these contacts first | The unique constraint fails, the whole approval rolls back: "The applicant's contact details were registered by another record in the meantime. Please try again." |

A matched account is used as it is. Its name and contact details are never overwritten with what a visitor typed
(decision 18). Otherwise anybody could change an existing customer's e-mail address by sending an application.

## 7.5 Events after commit

![Notification layer with the listeners](../uml/png/class-notification.png)

`AdoptionService` publishes the events with `ApplicationEventPublisher` **inside** the transaction, but
`AdoptionNotificationListener` uses `@TransactionalEventListener(phase = AFTER_COMMIT)`. Spring holds the events until
the commit succeeds and drops them on rollback. Only decisions that were really saved are announced:

- `PetAdoptedEvent(listingId, petId, newOwnerId, newOwnerCreated)` → welcome message to the new owner
  (`notifyUser`: e-mail if they have one, otherwise SMS). If `newOwnerCreated` is true, it also explains how to log in
  with a code.
- `ApplicationRejectedEvent(applicationId)` → a polite refusal to the contact on the application (`notifyContact`).

The listener runs in its own transaction (`REQUIRES_NEW`, CLAUDE.md rule 12) and hands the message to
`AsyncNotificationDispatcher`, so the vet's request never waits for the mail server. A failed send is logged with the
contact masked and does not undo the adoption. The event records were agreed in `CLAUDE.md` first. Ceylin
wrote the listener (C6) while Yusuf wrote the service (Y5/Y6), and neither side depends on the other's classes.
More about the listeners: chapter 4.

## 7.6 Tests

- `AdoptionServiceTest` (unit, Mockito): find by e-mail, then by phone, create a new owner, e-mail of one user and
  phone of another, staff and inactive matches, a contact registered in the meantime, the other pending applications
  rejected with one event each, approval only from `ACTIVE`/`RESERVED`, an application of another listing is 404,
  a decided application cannot be decided again, close rejects the pending applications.
- `AdoptionApprovalIT` (Testcontainers): an approved applicant logs in with a code and sees the pet with its
  vaccinations; a rolled-back or failed approval changes nothing and sends nothing; closing a listing tells the
  applicants.
- `AdoptionConcurrencyIT`: parallel submits of the same contact create one application.
- `AdoptionControllerTest`, `PublicAdoptionControllerTest`, `PublicAdoptionControllerIT`: access rules, CSRF, buttons,
  filters, duplicate and consent errors, draft listings are 404.
