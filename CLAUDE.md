# Barbershop booking

Portfolio rebuild of `barbershop-management-system`. PRD (source of truth):
https://claude.ai/artifact/FRcTWNYFXMrecsYoHctWZG

## Decisions
- Spring Boot 4.2 (Java 17) in `backend/`, React + Vite + TypeScript in `frontend/`, PostgreSQL with Flyway.
- Guests book with name, phone and email; a secret link allows rescheduling. Only staff log in.
- RM10 deposit through Stripe Checkout, test mode, cards only. Slot held 10 minutes.
- Only a signature-verified Stripe webhook marks a booking paid.
- Money in integer sen, times in `timestamptz`, shop timezone Asia/Kuala_Lumpur.

## Commands
- Database: `docker compose up -d` (port 5433)
- Backend tests: `cd backend && ./mvnw verify` (needs Docker; use JDK 17)
- Frontend: `cd frontend && npm run dev`

## Status
- M1 in progress: scaffold, schema, CI, `GET /api/services` and `GET /api/barbers` done. Next: availability
  endpoint (slot starts every 15 minutes, suggested and not objected to), free-slot page, deployment.
- Email and hosting providers not chosen yet.
- Do not push to GitHub until asked.
