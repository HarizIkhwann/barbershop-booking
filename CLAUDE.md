# Barbershop booking

Portfolio rebuild of `barbershop-management-system`. PRD (source of truth):
https://claude.ai/artifact/FRcTWNYFXMrecsYoHctWZG

## Decisions
- Spring Boot 4.2 (Java 17) in `backend/`, React + Vite + TypeScript in `frontend/`, PostgreSQL with Flyway.
- Guests book with name, phone and email; a secret link allows rescheduling. Only staff log in.
- RM10 deposit through Stripe Checkout, test mode, cards only. Slot held 10 minutes.
- Only a signature-verified Stripe webhook marks a booking paid.
- Bookable from today to 14 days ahead. Same-day needs no notice. Slots count from the shift start.
- Money in integer sen, times in `timestamptz`, shop timezone Asia/Kuala_Lumpur.
- Data access: SQL through `JdbcClient` in repository classes for `booking`, `payment` and `availability`, because the row
  lock, `ON CONFLICT` and the overlap rule are clearest as SQL. JPA only for plain create/read/update (catalog, and the
  staff CRUD later). Do not convert booking or payment to JPA without a new spec.

## Commands
- Database: `docker compose up -d` (port 5433)
- Backend tests: `cd backend && ./mvnw verify` (needs Docker; use JDK 17)
- Frontend: `cd frontend && npm run dev`

## Git
- Never commit or push to `main` directly: it deploys the live site.
- Put each piece of work on its own branch (`feature/…`, `fix/…`, `docs/…`), push it and open a PR.
- The user reviews and merges. Merge only when CI is green.
- Do not push to GitHub until asked.
- Tasks live on the Notion board "Spring Boot tasks". Write a task's spec there and get it approved before coding.

## Status
- M1 in progress: scaffold, schema, CI, `GET /api/services` and `GET /api/barbers`, `GET /api/availability`
  (slot starts every 15 minutes, suggested and not objected to) and deployment done. Free-slot page built.
- M2 built locally and reviewed against Stripe's integration plan (hosted Checkout). Creating and expiring a real
  sandbox checkout works (sandbox `barbershop sandbox`). Paying with a test card and the signed webhook
  work locally and on the live site (2026-12-15).
  Missing: an email provider (emails are only logged).
- M3 reschedule built: a confirmed booking moves once, to another time with the same barber and service, until 24 hours
  before it starts (`POST /api/manage/{token}/reschedule`, `rescheduled_at`).
- M4 barber login built: `/staff` shows a barber's day and marks visits completed or no-show. `app.demo=true` (demo and
  dev profiles) masks customers, shows the demo password `barber-demo` and adds finished sample visits.
- Booking and lookups are rate limited per address (`ratelimit/`, in memory); 2 unpaid holds per email or phone.
- Run backend checks with `./mvnw clean verify`: the VS Code Java extension writes into `target/`.
- Hosting: Render free web service (Docker, `Dockerfile` at the root) and Neon Postgres, Singapore.
  Live at https://barbershop-booking-rpo7.onrender.com (first deploy 2026-12-15).
  Every push to `main` deploys once its CI checks pass (Render: After CI Checks Pass).
- Email provider not chosen yet. It must send through a web API: Render free blocks ports 25, 465, 587.
