# 5. Owner portal and `PetProfileFacade` (Facade)

> Author: Ceylin (C7) · Related: `docs/requirements.md` (FR-07…FR-10, NFR-05)

## 5.1 Problem

A pet page needs data from several places: the pet, its vaccination records, the status of each dose
(overdue, due soon, ok), the age text and the status badge. If the controller collected all this itself it would
contain business rules, and the view would end up with entities.

## 5.2 Design

`pet.service.PetProfileFacade` is the single, simple entry point for the owner portal. A controller makes one call and gets a DTO:

| Method | Returns | Used by |
|---|---|---|
| `listForOwner(ownerId)` | `List<PetSummaryDto>` (card list: name, species, breed, age, nearest status, photo) | `GET /my/pets` |
| `profileOf(petId, ownerId)` | `PetProfileDto` (identity card, upcoming/overdue box, full vaccination timeline) | `GET /my/pets/{id}` |

Behind the facade it combines `PetRepository`, `VaccinationRepository`, `VaccinationStatusCalculator` and `AgeFormatter`.
The controller does not know these classes exist (CLAUDE.md rule 1: no business logic in controllers, no entities in views).

## 5.3 Rules inside the facade

- **Ownership (IDOR):** `profileOf` loads the pet with `findByIdAndOwnerId`. A pet that does not exist or belongs to someone else throws `NotFoundException`, which becomes the 404 page.
- **Latest dose rule:** for each vaccine only the newest record is current and gets a status; older doses are shown in the timeline but count as finished (status `NONE`). A pet vaccinated again last month is therefore not "overdue" because of last year's record.
- **Nearest status:** the badge on the card is the status of the earliest next-due date among the current records; `NONE` if nothing is scheduled.
- **Attention box:** current doses that are `OVERDUE` or `DUE_SOON` (30 days), sorted by due date.
- **No N+1 queries:** the card list loads the vaccinations of all pets with one query and groups them in memory.
- **Safe photos:** the DTO only contains a photo URL that passes `PhotoUrls.isAllowed`.
- The class is `@Transactional(readOnly = true)`.

`VaccinationStatusCalculator.statusOf(nextDueDate)` returns `NONE` for no date, `OVERDUE` before today, `DUE_SOON` within
30 days and `OK` otherwise. The veterinarian dashboard and the reminder job use the same "latest dose" meaning;
`LatestDoseRuleParityTest` checks that the portal and the dashboard agree.

## 5.4 Printing

The pet page has a print button; an `@media print` style hides the navigation and shows a plain vaccination card (FR-09).

## 5.5 Tests

`PetProfileFacadeTest` (latest record rule, OVERDUE and DUE_SOON, another owner's pet gives `NotFoundException`),
`LatestDoseRuleParityTest`, `VaccinationStatusCalculatorTest`, `AgeFormatterTest`, `OwnerPortalControllerIT` (an owner
gets 200 for their own pet and 404 for an unknown id), `PetRepositoryTest` (`findByIdAndOwnerId` is empty for another owner's pet).
