-- Sample data. Loaded only with the "dev" (local) or "demo" (live site) profile.
-- Both barbers and the owner have the public demo password "barber-demo". This is its BCrypt hash.
-- DO UPDATE, so databases seeded before there was a login get it too.
INSERT INTO staff_user (email, password_hash, role) VALUES
    ('ali@example.com', '$2a$10$zJkEOf.r63B0xCTYHUxzbuixrEtsL9BoyHKr8B8uWV4B8PBDT0wDW', 'BARBER'),
    ('siva@example.com', '$2a$10$zJkEOf.r63B0xCTYHUxzbuixrEtsL9BoyHKr8B8uWV4B8PBDT0wDW', 'BARBER'),
    ('owner@example.com', '$2a$10$zJkEOf.r63B0xCTYHUxzbuixrEtsL9BoyHKr8B8uWV4B8PBDT0wDW', 'ADMIN')
ON CONFLICT (email) DO UPDATE SET password_hash = EXCLUDED.password_hash;

INSERT INTO barber (staff_user_id, display_name)
SELECT s.id, v.name
FROM (VALUES ('ali@example.com', 'Ali'), ('siva@example.com', 'Siva')) AS v (email, name)
JOIN staff_user s ON s.email = v.email
ON CONFLICT (staff_user_id) DO NOTHING;

INSERT INTO service (name, duration_min, price_sen)
SELECT v.name, v.duration_min, v.price_sen
FROM (VALUES ('Haircut', 30, 2500), ('Beard trim', 15, 1500), ('Haircut and beard', 45, 3500))
    AS v (name, duration_min, price_sen)
WHERE NOT EXISTS (SELECT 1 FROM service s WHERE s.name = v.name);

-- Monday to Saturday, 10:00 to 20:00.
INSERT INTO working_hours (barber_id, weekday, start_time, end_time)
SELECT b.id, d, TIME '10:00', TIME '20:00'
FROM barber b
CROSS JOIN generate_series(1, 6) AS d
WHERE NOT EXISTS (SELECT 1 FROM working_hours w WHERE w.barber_id = b.id AND w.weekday = d);
