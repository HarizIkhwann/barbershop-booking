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
