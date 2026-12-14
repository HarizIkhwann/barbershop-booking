CREATE EXTENSION IF NOT EXISTS btree_gist;

CREATE TABLE staff_user (
    id            bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    email         text NOT NULL UNIQUE,
    password_hash text NOT NULL,
    role          text NOT NULL CHECK (role IN ('ADMIN', 'BARBER'))
);

CREATE TABLE barber (
    id            bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    staff_user_id bigint NOT NULL UNIQUE REFERENCES staff_user (id),
    display_name  text NOT NULL,
    active        boolean NOT NULL DEFAULT true
);

CREATE TABLE service (
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name         text NOT NULL,
    duration_min integer NOT NULL CHECK (duration_min > 0),
    price_sen    integer NOT NULL CHECK (price_sen >= 0),
    active       boolean NOT NULL DEFAULT true
);

CREATE TABLE working_hours (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    barber_id  bigint NOT NULL REFERENCES barber (id),
    weekday    smallint NOT NULL CHECK (weekday BETWEEN 1 AND 7), -- ISO: 1 = Monday
    start_time time NOT NULL,
    end_time   time NOT NULL,
    CHECK (end_time > start_time)
);

CREATE TABLE time_off (
    id        bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    barber_id bigint NOT NULL REFERENCES barber (id),
    starts_at timestamptz NOT NULL,
    ends_at   timestamptz NOT NULL,
    reason    text,
    CHECK (ends_at > starts_at)
);

CREATE TABLE booking (
    id                bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    barber_id         bigint NOT NULL REFERENCES barber (id),
    service_id        bigint NOT NULL REFERENCES service (id),
    customer_name     text NOT NULL,
    phone             text NOT NULL,
    email             text NOT NULL,
    starts_at         timestamptz NOT NULL,
    ends_at           timestamptz NOT NULL,
    status            text NOT NULL CHECK (status IN
                      ('PENDING_PAYMENT', 'CONFIRMED', 'COMPLETED', 'NO_SHOW', 'EXPIRED')),
    hold_expires_at   timestamptz,
    manage_token_hash text NOT NULL UNIQUE,
    price_sen         integer NOT NULL CHECK (price_sen >= 0),
    deposit_sen       integer NOT NULL CHECK (deposit_sen >= 0),
    CHECK (ends_at > starts_at),
    CONSTRAINT no_overlap EXCLUDE USING gist (
        barber_id WITH =,
        tstzrange(starts_at, ends_at) WITH &&
    ) WHERE (status IN ('PENDING_PAYMENT', 'CONFIRMED', 'COMPLETED', 'NO_SHOW'))
);

CREATE TABLE payment (
    id                bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    booking_id        bigint NOT NULL REFERENCES booking (id),
    stripe_session_id text NOT NULL UNIQUE,
    amount_sen        integer NOT NULL CHECK (amount_sen > 0),
    status            text NOT NULL,
    paid_at           timestamptz,
    refunded_at       timestamptz
);

CREATE TABLE webhook_event (
    id              bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    stripe_event_id text NOT NULL UNIQUE,
    event_type      text NOT NULL,
    payload         text NOT NULL,
    received_at     timestamptz NOT NULL DEFAULT now()
);
