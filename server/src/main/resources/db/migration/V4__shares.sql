-- SPDX-License-Identifier: AGPL-3.0-only
CREATE TABLE share_links (
    id            VARCHAR(36)  NOT NULL PRIMARY KEY,
    shoot_id      VARCHAR(36)  NOT NULL,
    token         VARCHAR(64)  NOT NULL,
    role          VARCHAR(20)  NOT NULL,
    permissions   TEXT         NOT NULL,
    password_hash VARCHAR(255),
    watermark     BOOLEAN      NOT NULL,
    use_branding  BOOLEAN      NOT NULL,
    notify        BOOLEAN      NOT NULL,
    expires_at    BIGINT,
    revoked_at    BIGINT,
    created_at    BIGINT       NOT NULL,
    created_by    VARCHAR(36)  NOT NULL,
    CONSTRAINT uq_share_token UNIQUE (token),
    CONSTRAINT fk_share_shoot FOREIGN KEY (shoot_id) REFERENCES shoots (id)
);
CREATE INDEX ix_share_shoot ON share_links (shoot_id);

CREATE TABLE share_sessions (
    id           VARCHAR(36) NOT NULL PRIMARY KEY,
    share_id     VARCHAR(36) NOT NULL,
    token_hash   VARCHAR(64) NOT NULL,
    display_name VARCHAR(80) NOT NULL,
    created_at   BIGINT      NOT NULL,
    expires_at   BIGINT      NOT NULL,
    CONSTRAINT uq_share_session_token UNIQUE (token_hash),
    CONSTRAINT fk_share_session_link FOREIGN KEY (share_id) REFERENCES share_links (id)
);
CREATE INDEX ix_share_session_share ON share_sessions (share_id);
