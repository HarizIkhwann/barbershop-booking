# Barbershop booking

Guests book a barber online and pay a RM10 deposit (Stripe test mode). Work in progress.

## Run locally

Needs Java 17, Node 24 and Docker.

```powershell
docker compose up -d
cd backend; ./mvnw spring-boot:run "-Dspring-boot.run.profiles=dev"   # dev adds sample data
cd frontend; npm install; npm run dev
```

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

4. Set the health check path to `/` so health checks do not query the database.

Every push to `main` then deploys. The free instance sleeps after 15 minutes without visitors and is
slow to wake.
