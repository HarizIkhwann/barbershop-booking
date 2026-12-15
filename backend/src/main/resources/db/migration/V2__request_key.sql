-- A repeated booking request is recognised by the key the browser sends, so it can be answered with the
-- same payment page instead of a second hold. A key belongs to at most one live booking.
ALTER TABLE booking ADD COLUMN request_key text;

CREATE UNIQUE INDEX booking_request_key ON booking (request_key)
    WHERE request_key IS NOT NULL AND status <> 'EXPIRED';

ALTER TABLE payment ADD COLUMN checkout_url text;
