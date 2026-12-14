# Barbershop booking

Guests book a barber online and pay a RM10 deposit (Stripe test mode). Work in progress.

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

Every push to `main` then deploys. The free instance sleeps after 15 minutes without visitors and is
slow to wake.
