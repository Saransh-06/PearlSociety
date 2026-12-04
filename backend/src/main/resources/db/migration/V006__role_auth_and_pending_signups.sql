-- Pearl Society Phase 5/Auth: pending resident signups, society-scoped admin Argon2id credentials,
-- and admin_login OTP purpose separation.
-- Forward-only migration for MySQL 8.0.16+.

ALTER TABLE email_otps
    MODIFY COLUMN purpose ENUM('signup_verification', 'login', 'admin_login', 'password_reset', 'email_change') NOT NULL;

-- TiDB does not support MODIFY COLUMN on a column that participates in a PRIMARY KEY.
-- Rebuild email_otp_limits with VARCHAR(32) + CHECK constraint while preserving existing rows.
CREATE TABLE email_otp_limits_v6 (
    normalized_email VARCHAR(255) NOT NULL,
    purpose VARCHAR(32) NOT NULL,
    window_started_at DATETIME(6) NOT NULL,
    request_count TINYINT UNSIGNED NOT NULL DEFAULT 0,
    last_requested_at DATETIME(6) NULL,
    PRIMARY KEY (normalized_email, purpose),
    CONSTRAINT chk_otp_limit_purpose CHECK (purpose IN ('signup_verification', 'login', 'admin_login', 'password_reset', 'email_change')),
    CONSTRAINT chk_otp_limit_v6_count CHECK (request_count <= 3)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

INSERT INTO email_otp_limits_v6 (normalized_email, purpose, window_started_at, request_count, last_requested_at)
SELECT normalized_email, CAST(purpose AS CHAR(32)), window_started_at, request_count, last_requested_at
FROM email_otp_limits;

DROP TABLE email_otp_limits;
RENAME TABLE email_otp_limits_v6 TO email_otp_limits;

CREATE TABLE IF NOT EXISTS pending_resident_signups (
    id BIGINT NOT NULL AUTO_INCREMENT,
    email VARCHAR(255) NOT NULL,
    normalized_email VARCHAR(255) NOT NULL,
    full_name VARCHAR(255) NOT NULL,
    phone VARCHAR(32) NULL,
    society_id BIGINT NOT NULL,
    building_id BIGINT NULL,
    flat_id BIGINT NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    consumed_at DATETIME(6) NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uq_pending_signup_email UNIQUE (normalized_email),
    CONSTRAINT chk_pending_signup_email_norm CHECK (normalized_email = LOWER(TRIM(normalized_email))),
    CONSTRAINT fk_pending_signup_society FOREIGN KEY (society_id) REFERENCES societies(id) ON DELETE RESTRICT,
    CONSTRAINT fk_pending_signup_building_society FOREIGN KEY (building_id, society_id)
        REFERENCES buildings(id, society_id) ON DELETE RESTRICT,
    CONSTRAINT fk_pending_signup_flat_society FOREIGN KEY (flat_id, society_id)
        REFERENCES flats(id, society_id) ON DELETE RESTRICT,
    INDEX idx_pending_signup_expiry (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS admin_credentials (
    id BIGINT NOT NULL AUTO_INCREMENT,
    society_id BIGINT NOT NULL,
    membership_id BIGINT NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    must_change_password BOOLEAN NOT NULL DEFAULT FALSE,
    failed_attempts TINYINT UNSIGNED NOT NULL DEFAULT 0,
    locked_until DATETIME(6) NULL,
    last_failed_at DATETIME(6) NULL,
    password_updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uq_admin_cred_membership UNIQUE (membership_id),
    CONSTRAINT fk_admin_cred_membership_society FOREIGN KEY (membership_id, society_id)
        REFERENCES society_memberships(id, society_id) ON DELETE CASCADE,
    CONSTRAINT fk_admin_cred_society FOREIGN KEY (society_id) REFERENCES societies(id) ON DELETE RESTRICT,
    INDEX idx_admin_cred_society (society_id, locked_until)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
