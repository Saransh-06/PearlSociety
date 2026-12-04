-- Pearl Society V016: store optional Argon2id password_hash on pending_resident_signups
-- until email OTP verification succeeds, then transfer to resident_credentials.
-- Forward-only, backward-compatible migration for MySQL 8.0+ and TiDB.

ALTER TABLE pending_resident_signups ADD COLUMN password_hash VARCHAR(255) NULL;
