# Barbershop booking

Book a chair online and pay a RM10 deposit to hold it. A portfolio rebuild of a barbershop management system:
Spring Boot API, React page, PostgreSQL, Stripe Checkout.

**Live demo: https://barbershop-booking-rpo7.onrender.com**

- The free server sleeps when nobody visits, so the first load can take about a minute.
- Payments run in Stripe **test mode**. Pay with card `4242 4242 4242 4242`, any future date and any CVC. No real money moves.
- **Email is not fully implemented.** No email provider is set up, so confirmation emails are only written to the
  server log and a guest never receives the secret link for changing a booking.

## What it looks like

| Service | Time |
|---|---|
| ![Choosing a service on a phone](docs/screenshots/booking-1-service-mobile.png) | ![Choosing a time on a phone](docs/screenshots/booking-2-time-mobile.png) |

![Booking on desktop: pick a barber, a day and a time, with the booking slip beside it](docs/screenshots/booking-2-time-desktop.png)

Changing a booking from its secret link, and a barber's day view:

![Changing the time of a booking](docs/screenshots/reschedule-desktop.png)

![A barber's day with the customers' details masked](docs/screenshots/staff-day-desktop.png)

## What it does

- Guests book with a name, phone and email. There are no customer accounts.
- The RM10 deposit is taken through Stripe Checkout. The time is held for 10 minutes while the guest pays.
- Only a Stripe webhook with a verified signature marks a booking as paid.
- Bookable from today to 14 days ahead, in 15-minute steps, with any barber or a chosen one.
- A secret link lets a guest move a confirmed booking once, up to 24 hours before it starts.
- Barbers log in at `/staff` to see their day and mark visits completed or no-show.
- The owner logs in at `/staff` too, sees every barber's bookings for the next 14 days (filter by dates, barber and
  status) and can move one to another time or barber.
- The owner also records a barber's time off (whole days or hours; refused while a booking is inside it, with the
  clashing bookings listed) and keeps a list of deposits to refund. Refunds are made by hand in the Stripe dashboard,
  then recorded in the app with a note.
- The owner edits the shop too: services (add, change price and length, turn off), barbers (add with a login, rename,
  reset the password, turn off) and each barber's weekly hours. Nothing is deleted, and a change that would leave a
  booking outside the hours (or with a barber who is turned off) is refused with the bookings listed.
- Booking and link lookups are rate limited per address.

### Try the staff side

Open `/staff` on the demo. The page shows the demo logins, one for a barber and one for the owner. It is public on purpose, and the demo hides customers'
details (a name like "Aina R.", a phone number ending in three digits, no email).

### Not built yet

- **Emails.** Confirmation emails are only written to the log, so a guest never receives the secret link by email.
  An email sender exists but stays off until an email provider is set up.
- **Barbers changing their own password**, and ending a turned-off barber's session at once.

## Design decisions

- **SQL where it matters.** Booking, payment and availability use SQL through `JdbcClient`, because the row lock,
  `ON CONFLICT` and the overlap rule are clearest as SQL. JPA is used only for plain create, read and update.
- **Money in sen** (integers), **times as `timestamptz`**, and one shop time zone (Asia/Kuala_Lumpur).
- **No double bookings or double charges.** Booking creation takes an `Idempotency-Key`, and a retry finds the same hold.
- **Tests use a real PostgreSQL** (Testcontainers), not an in-memory stand-in.

## Built with

Spring Boot 4.2 (Java 17), React, Vite and TypeScript, PostgreSQL with Flyway, Stripe Checkout, Docker,
GitHub Actions, Render and Neon.

## Run locally

Needs Java 17, Node 24 and Docker.

```powershell
docker compose up -d
cd backend; ./mvnw spring-boot:run "-Dspring-boot.run.profiles=dev"   # dev adds sample data
cd frontend; npm install; npm run dev
```

## Payments (Stripe test mode)

Without keys the app runs, but booking answers "online payment is not set up".

1. Copy `backend/.env.example` to `backend/.env` and add your test secret key (`sk_test_...`). Once a payment works you can switch to a
   narrower restricted key (`rk_test_...`).
2. Install the [Stripe CLI](https://docs.stripe.com/stripe-cli), run `stripe login`, then keep this running:
   `stripe listen --events "checkout.session.completed,checkout.session.expired" --forward-to localhost:8080/api/payments/stripe/webhook`
   (keep the quotes: without them PowerShell breaks the event list and nothing is forwarded).
3. Put the `whsec_...` secret it prints into `backend/.env`, then start the backend.
4. Book a time and pay with card `4242 4242 4242 4242`, any future date and any CVC.

No email provider is set up yet. With the `dev` profile the confirmation email is printed in the backend log.

## Test

```powershell
cd backend; ./mvnw verify   # starts its own PostgreSQL in Docker
```

## Deploy (Render + Neon)

One Docker image serves the API and the React page.

1. **Neon:** create a project with Postgres 17 in AWS Singapore (`ap-southeast-1`). In the connection
   details, turn connection pooling **off** and note the host, database, user and password.
2. **Render:** New > Web Service, connect this repository, runtime **Docker**, region Singapore,
   instance type **Free**.
3. Add these environment variables in Render:

   | Name | Value |
   |---|---|
   | `DB_URL` | `jdbc:postgresql://<host>/<database>?sslmode=require` |
   | `DB_USERNAME` | Neon user |
   | `DB_PASSWORD` | Neon password |
   | `SPRING_PROFILES_ACTIVE` | `demo` to load sample barbers and services; leave out for an empty shop |

   For payments also add `STRIPE_SECRET_KEY`, `STRIPE_WEBHOOK_SECRET` and `APP_BASE_URL` (the site's
   address). In Stripe, add a webhook endpoint at `<address>/api/payments/stripe/webhook` for
   `checkout.session.completed` and `checkout.session.expired`; its signing secret is the webhook secret.

4. Set the health check path to `/` so health checks do not query the database.

5. **Owner login (real shops):** the owner is a `staff_user` with role `ADMIN` and no barber row. Create one in SQL,
   with a BCrypt hash of the password (strength 10):

   ```sql
   INSERT INTO staff_user (email, password_hash, role) VALUES ('owner@yourshop.example', '<bcrypt hash>', 'ADMIN');
   ```

   The `demo` profile creates `owner@example.com` with the public demo password instead.

Every push to `main` then deploys. The free instance sleeps after 15 minutes without visitors and is
slow to wake.
