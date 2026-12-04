-- Pearl Society V011: invitation-gated society registration.
-- Stores only HMAC-SHA256 hashes of single-use, expiring operator invitations.
-- Forward-only, backward-compatible migration for MySQL 8.0+ and TiDB.

CREATE TABLE IF NOT EXISTS society_registration_invitations (
    id BIGINT NOT NULL AUTO_INCREMENT,
    token_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    society_name_hint VARCHAR(255) NULL,
    expires_at DATETIME(6) NOT NULL,
    used_at DATETIME(6) NULL,
    revoked_at DATETIME(6) NULL,
    created_society_id BIGINT NULL,
    created_admin_user_id BIGINT NULL,
    created_ip VARCHAR(45) NULL,
    redeemed_ip VARCHAR(45) NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uq_society_invite_token_hash UNIQUE (token_hash),
    CONSTRAINT fk_society_invite_society FOREIGN KEY (created_society_id) REFERENCES societies(id) ON DELETE RESTRICT,
    CONSTRAINT fk_society_invite_admin FOREIGN KEY (created_admin_user_id) REFERENCES users(id) ON DELETE SET NULL,
    INDEX idx_society_invite_status (expires_at, used_at, revoked_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
