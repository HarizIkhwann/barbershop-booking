-- Who recorded a manual refund, and a note (for example the Stripe refund id).
ALTER TABLE payment ADD COLUMN refunded_by text;
ALTER TABLE payment ADD COLUMN refund_note text;
