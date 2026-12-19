# 8. Adoption listing lifecycle (State)

> Author: Yusuf (Y7) · Related: `docs/requirements.md` (FR-21), `docs/uml/class-adoption-state.puml`, `docs/uml/adoption-state.puml`, `docs/decisions.md` (decisions 7, 16)

## 8.1 Problem

An adoption listing has five statuses: `DRAFT`, `ACTIVE`, `RESERVED`, `ADOPTED` and `CLOSED`. What a veterinarian may do
depends on the status: a draft can be published but not reserved, an adopted listing can never change, and only an
active listing accepts applications. With `if (status == …)` checks, these rules would be spread over the service,
the controller and the templates. One forgotten branch would allow an invalid transition, for example re-opening an
adopted pet.

## 8.2 Why State

The State pattern puts the behaviour of each status into its own class. The listing asks its current state object
what is allowed, instead of checking its status everywhere.

- **One place per status.** Everything `RESERVED` allows is in `ReservedState`, and nowhere else.
- **Invalid by default.** A new operation is forbidden in every state until a state allows it on purpose.
- **Closed for modification.** A new status is a new class and one `case` in `state()`. The service and the views do
  not change.
- **Testable without Spring or a database.** The state classes are plain Java.

## 8.3 Design

![State pattern class diagram](../uml/png/class-adoption-state.png)

- `ListingState` (interface) has two abstract methods, `status()` and `acceptsApplications()`, and six transition
  methods: `publish`, `reserve`, `release`, `complete`, `close`, `reopen`. The transition methods are **default
  methods that throw** `IllegalStateTransitionException`.
- `DraftState`, `ActiveState`, `ReservedState`, `AdoptedState` and `ClosedState` override only their valid transitions.
  `AdoptedState` overrides none: it is final.
- A transition **returns the next status** and has no side effects. The entity stores the status as `VARCHAR`;
  `AdoptionListing.state()` creates the matching state object with a `switch` on `status`. The state is not a field, so
  nothing extra is persisted.
- `IllegalStateTransitionException` extends `AdoptionRuleException`. Its message names the status and the operation
  ("A listing with status Adopted cannot be reopened."), and controllers show it as a flash message.
- `ListingAction` (`PUBLISH`, `RESERVE`, `RELEASE`, `CLOSE`, `REOPEN`) maps a button and its URL segment
  (`POST /vet/adoptions/{id}/{action}`) to one transition method.

## 8.4 Transition table

| From \ Operation | `publish` | `reserve` | `release` | `complete` | `close` | `reopen` | Accepts applications |
|---|---|---|---|---|---|---|---|
| `DRAFT` | **ACTIVE** | ✗ | ✗ | ✗ | ✗ | ✗ | no |
| `ACTIVE` | ✗ | **RESERVED** | ✗ | **ADOPTED** | **CLOSED** | ✗ | **yes** |
| `RESERVED` | ✗ | ✗ | **ACTIVE** | **ADOPTED** | **CLOSED** | ✗ | no |
| `ADOPTED` | ✗ | ✗ | ✗ | ✗ | ✗ | ✗ | no |
| `CLOSED` | ✗ | ✗ | ✗ | ✗ | ✗ | **DRAFT** | no |

✗ = throws `IllegalStateTransitionException`. `RESERVED` is optional: approval is allowed directly from `ACTIVE`
(decision 7).

## 8.5 How invalid transitions are blocked

1. **No button.** The vet page shows only `ListingAction.allowedIn(listing.state())`: each action is tried on the state
   object and kept if it does not throw. The state classes are the only transition table; there is no second list
   in the controller or the template (decision 16). The Approve button uses the same check for `complete()`.
2. **No URL for `complete`.** `complete()` is not a `ListingAction`. `POST /vet/adoptions/{id}/complete` and any
   unknown action give **404**. A listing becomes `ADOPTED` only through `approve()`, which also transfers the pet, so
   there is never an adopted listing without a new owner.
3. **The service always asks the state.** `transition()` and `approve()` lock the listing row, then call the state
   object. A forged POST, an old browser tab or a double click therefore still meets the rule, and with the lock two
   requests cannot both pass it.
4. **Extra rules on top of the state:** publishing needs a pet without an owner, and the visitor's apply checks
   `acceptsApplications()` and that the pet has no owner.
5. **Database:** `adoption_listings_status_chk` refuses any status that is not one of the five values.

## 8.6 Tests

- `ListingStateTest` tests the **whole matrix**: 5 states × 6 operations = 30 parameterized cases. Every
  pair not in the valid list must throw. It also checks that each state object belongs to its status, that only
  `ACTIVE` accepts applications, that the error message names the status and the operation, that the buttons are
  exactly the allowed manual transitions, and that `complete` is not a manual action.
- `AdoptionServiceTest`: a valid transition changes the status and `updated_at`; an invalid one throws and changes
  nothing; approval fails unless the listing is `ACTIVE` or `RESERVED`; the Approve button follows the state.
- `AdoptionControllerTest`: the detail page shows only the valid buttons for each status; a forced invalid transition
  shows the error; `complete` and unknown actions are 404; transitions need the CSRF token.
