-- SPDX-License-Identifier: AGPL-3.0-only
-- Portable across SQLite, MariaDB and PostgreSQL:
-- ids are UUID strings, times are epoch milliseconds, JSON is stored as TEXT.

CREATE TABLE organizations (
    id          VARCHAR(36)  NOT NULL PRIMARY KEY,
    name        VARCHAR(200) NOT NULL,
    created_at  BIGINT       NOT NULL
);

CREATE TABLE users (
    id            VARCHAR(36)  NOT NULL PRIMARY KEY,
    org_id        VARCHAR(36)  NOT NULL,
    email         VARCHAR(254) NOT NULL,
    display_name  VARCHAR(100) NOT NULL,
    password_hash VARCHAR(255),
    role          VARCHAR(20)  NOT NULL,
    locale        VARCHAR(10)  NOT NULL,
    disabled      BOOLEAN      NOT NULL,
    created_at    BIGINT       NOT NULL,
    CONSTRAINT uq_users_email UNIQUE (email),
    CONSTRAINT fk_users_org FOREIGN KEY (org_id) REFERENCES organizations (id)
);

CREATE TABLE sessions (
    token_hash  VARCHAR(64) NOT NULL PRIMARY KEY,
    user_id     VARCHAR(36) NOT NULL,
    created_at  BIGINT      NOT NULL,
    expires_at  BIGINT      NOT NULL,
    CONSTRAINT fk_sessions_user FOREIGN KEY (user_id) REFERENCES users (id)
);
CREATE INDEX ix_sessions_user ON sessions (user_id);

CREATE TABLE api_keys (
    id           VARCHAR(36)  NOT NULL PRIMARY KEY,
    user_id      VARCHAR(36)  NOT NULL,
    name         VARCHAR(100) NOT NULL,
    prefix       VARCHAR(16)  NOT NULL,
    key_hash     VARCHAR(64)  NOT NULL,
    scopes       VARCHAR(100) NOT NULL,
    shoot_ids    TEXT         NOT NULL,
    created_at   BIGINT       NOT NULL,
    last_used_at BIGINT,
    revoked_at   BIGINT,
    CONSTRAINT uq_api_keys_hash UNIQUE (key_hash),
    CONSTRAINT fk_api_keys_user FOREIGN KEY (user_id) REFERENCES users (id)
);
CREATE INDEX ix_api_keys_user ON api_keys (user_id);

CREATE TABLE shoots (
    id             VARCHAR(36)  NOT NULL PRIMARY KEY,
    org_id         VARCHAR(36)  NOT NULL,
    name           VARCHAR(200) NOT NULL,
    client_name    VARCHAR(200),
    mode           VARCHAR(20)  NOT NULL,
    status         VARCHAR(20)  NOT NULL,
    cover_asset_id VARCHAR(36),
    tools          TEXT         NOT NULL,
    tags           TEXT         NOT NULL,
    created_at     BIGINT       NOT NULL,
    updated_at     BIGINT       NOT NULL,
    CONSTRAINT fk_shoots_org FOREIGN KEY (org_id) REFERENCES organizations (id)
);
CREATE INDEX ix_shoots_org_status ON shoots (org_id, status);
CREATE INDEX ix_shoots_org_created ON shoots (org_id, created_at);

CREATE TABLE assets (
    id               VARCHAR(36)  NOT NULL PRIMARY KEY,
    shoot_id         VARCHAR(36)  NOT NULL,
    kind             VARCHAR(10)  NOT NULL,
    filename         VARCHAR(255) NOT NULL,
    state            VARCHAR(20)  NOT NULL,
    mime_type        VARCHAR(100),
    size             BIGINT,
    width            INTEGER,
    height           INTEGER,
    duration_ms      BIGINT,
    color_profile    VARCHAR(200),
    captured_at      BIGINT,
    current_revision INTEGER      NOT NULL,
    created_at       BIGINT       NOT NULL,
    CONSTRAINT fk_assets_shoot FOREIGN KEY (shoot_id) REFERENCES shoots (id)
);
CREATE INDEX ix_assets_shoot ON assets (shoot_id, filename);

CREATE TABLE review_states (
    asset_id    VARCHAR(36)  NOT NULL,
    actor_id    VARCHAR(36)  NOT NULL,
    stars       INTEGER      NOT NULL,
    label       VARCHAR(10),
    flag        VARCHAR(10),
    liked       BOOLEAN      NOT NULL,
    version     BIGINT       NOT NULL,
    updated_at  BIGINT       NOT NULL,
    updated_by  VARCHAR(100) NOT NULL,
    PRIMARY KEY (asset_id, actor_id),
    CONSTRAINT fk_review_asset FOREIGN KEY (asset_id) REFERENCES assets (id)
);

CREATE TABLE audit_log (
    id        VARCHAR(36)  NOT NULL PRIMARY KEY,
    org_id    VARCHAR(36)  NOT NULL,
    shoot_id  VARCHAR(36),
    actor     VARCHAR(100) NOT NULL,
    action    VARCHAR(60)  NOT NULL,
    data      TEXT         NOT NULL,
    at        BIGINT       NOT NULL
);
CREATE INDEX ix_audit_shoot_at ON audit_log (shoot_id, at);
CREATE INDEX ix_audit_org_at ON audit_log (org_id, at);
