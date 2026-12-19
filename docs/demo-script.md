# Demo script (about 7 minutes)

> Author: Ceylin (C7). Follows the presentation flow in `docs/TASKS.md`. All data comes from the seed
> (`db/seed/V1000__demo_data.sql`, `V1001__demo_pets_vaccines_adoptions.sql`); its dates are relative to the
> current day, so the statuses below are the same on any day the database is freshly created.

## Before the presentation (10 minutes earlier)

1. Start from a clean database, so no reminder or application from a rehearsal is left:
   ```bash
   docker compose down -v
   docker compose up --build -d
   ```
2. Open these tabs:
   - **Window A (normal):** http://localhost:8080 (visitor, later the veterinarian)
   - **Window B (private):** http://localhost:8080 (the new owner)
   - **Mailpit:** http://localhost:8025
   - IntelliJ with `docs/uml/png/class-notification.png` and `docs/uml/png/adoption-state.png`
3. Zoom the browser to about 125% so the room can read it.
4. Do **not** press "Send vaccination reminders now" or approve an application during the rehearsal, or sections 2 and 5 show a different result. If it happened, repeat step 1.

## Accounts used

| Who | Log in with | Code appears in |
|---|---|---|
| Dr. Elif Yılmaz (VET) | `elif.yilmaz@example.com` | Mailpit |
| Ayşe Demir (OWNER, has Max and Luna) | `ayse.demir@example.com` | Mailpit |
| Zeynep Arslan (OWNER, phone only) | `+905334445566` | `/vet/sms-outbox` |
| New visitor (created in step 2) | `0555 987 65 43` | `/vet/sms-outbox` |

## 1. Visitor: browse and apply (1.5 min) · Window A, not logged in

1. Home page → **Adoption**.
2. Show three active listings (Buddy, Shadow, Thumper) and Daisy, which is RESERVED. The draft listing for Ginger is not shown.
3. Filter **Species = Rabbit** → only Thumper remains. Filter **Age = Young (1–3 years)** → still Thumper.
4. Open **Thumper** → fill the form:
   - Name: `Deniz Ak`
   - Phone: `0555 987 65 43` (typed with spaces on purpose; it is stored as `+905559876543`)
   - Message: `I have a garden and lots of time.`
   - Tick the privacy consent → **Apply**.
5. The "application received" page appears.
6. *Say:* "Without the consent box the form is refused; a second pending application with the same phone on the same listing is refused too."
7. Optional: open Daisy → "Interview in progress. New applications are not accepted at the moment."

## 2. Veterinarian: log in with a code and approve (2 min) · Window A

1. **Log in** → `elif.yilmaz@example.com` → "If your details are registered, a verification code has been sent."
2. Mailpit → newest e-mail → copy the 6-digit code → paste → you land on the **Dashboard** (`/vet`).
3. Show the cards: owners, pets, vaccinations due within 7 days, pending applications.
4. **Listings** → Thumper → Deniz Ak's application is in the list.
5. Show the buttons: only the transitions that are valid for an ACTIVE listing are shown (State pattern).
6. Press **Approve** next to Deniz Ak → confirm the dialog ("Approve the application of Deniz Ak? Thumper will be transferred to them and the other pending applications will be rejected.") → you land on the new owner's page with "Thumper was transferred to Deniz Ak."
7. *Say:* "No user had this phone number, so a new owner account was created in the same transaction as the transfer. If the contact had belonged to an existing owner, the pet would have gone to that account without changing its details; a staff contact is refused."
8. Open **Thumper** from the owner's page → **Add vaccination** → Rabies → the next due date fills in one year later → **Add vaccination**.
9. **SMS outbox** → the welcome message to `+905559876543`: "Congratulations! Thumper is now yours. …" with how to log in with a code (the account is new).

## 3. New owner: log in by phone and see the vaccination card (1 min) · Window B

1. **Log in** → `0555 987 65 43`.
2. Window A, **SMS outbox** → reload → the code is on its own line in the newest message; copy it.
3. Window B → paste the code → **My pets** → Thumper card.
4. Open Thumper → identity card and the Rabies vaccination added in section 2. **Print** shows the plain print layout.
5. Window A, log out → **Adoption** → Thumper is no longer listed; its old address shows "This friend has found a home 🎉".

Optional (if time allows): log in as Ayşe Demir (code in Mailpit) → **My pets** → Max has a red "Overdue" badge, Luna a yellow "Due soon" badge.

## 4. Security (1 min)

1. Window B, on a pet page: change the id in the address bar to another pet's id (for example the next number) → **404 page**, not 403. *Say:* "403 would tell you that the pet exists."
2. Window B → **Log out** → **Log in** with Zeynep's phone `+905334445566` → enter `111111` five times → "Too many failed attempts, please request a new code". The real code from the SMS outbox no longer works either.
3. Press **Send a new code** right away → the button counts down; requesting earlier gives "Please wait … before requesting a new code".
4. *Say:* "The same messages appear for a phone number that is not registered, so the form does not reveal who is a customer. Codes are stored as BCrypt hashes and never written to the log."

## 5. Vaccination reminders (45 s) · Window A, veterinarian

1. **Dashboard** → **Send vaccination reminders now** → "3 reminders are being sent". The doses due within 7 days are Oliver (Rabies, in 2 days), Mia (Cat Combo, in 3 days) and Luna (Cat Combo, in 5 days).
2. Mailpit → reminders for Oliver (Fatma Öztürk) and Luna (Ayşe Demir).
3. SMS outbox → reminder for Mia (Zeynep Arslan has only a phone number).
4. Press the button again → "No new reminders: the due ones were already handled." *Say:* "Each dose is reminded once, even if two runs overlap."

## 6. Design (30 s) · IntelliJ

1. `class-notification.png`: "`NotificationSender` is a Strategy. For real SMS we add one class, for example `NetgsmSmsSender`; nothing else changes."
2. `adoption-state.png`: "Each listing status is a class and allows only its own transitions."

## Backup plan

| Problem | What to do |
|---|---|
| The app does not start in Docker | Show the recorded demo video (3–4 min, see "Final tasks" in `docs/TASKS.md`). |
| No e-mail in Mailpit | Check that the `mailpit` container runs (`docker compose ps`). Log in with a phone number instead and read the code in the SMS outbox. |
| "Please wait … before requesting a new code" | Use another account from the table, or wait for the countdown. |
| Reminders say "No new reminders" | They were sent during rehearsal; explain the rule, or reset with `docker compose down -v`. |
| Data was changed during rehearsal | `docker compose down -v && docker compose up --build -d` (about 1 minute). |
