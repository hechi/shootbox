-- SPDX-License-Identifier: AGPL-3.0-only
-- Accounts for people outside the team: collaborators and clients invited to single shoots (screen 17).

-- A user who only sees the shoots they are a member of
ALTER TABLE users ADD COLUMN shoot_scoped BOOLEAN DEFAULT FALSE NOT NULL;

-- Guests of a link may make an account
ALTER TABLE share_links ADD COLUMN guests_may_register BOOLEAN DEFAULT FALSE NOT NULL;

-- The account that claimed a guest session. The session is that account from then on.
ALTER TABLE share_sessions ADD COLUMN user_id VARCHAR(36);

CREATE TABLE shoot_members (
    shoot_id   VARCHAR(36) NOT NULL,
    user_id    VARCHAR(36) NOT NULL,
    role       VARCHAR(20) NOT NULL,
    added_by   VARCHAR(100) NOT NULL,
    created_at BIGINT      NOT NULL,
    PRIMARY KEY (shoot_id, user_id),
    CONSTRAINT fk_member_shoot FOREIGN KEY (shoot_id) REFERENCES shoots (id),
    CONSTRAINT fk_member_user FOREIGN KEY (user_id) REFERENCES users (id)
);
CREATE INDEX ix_member_user ON shoot_members (user_id);

CREATE TABLE invitations (
    id               VARCHAR(36)  NOT NULL PRIMARY KEY,
    org_id           VARCHAR(36)  NOT NULL,
    shoot_id         VARCHAR(36)  NOT NULL,
    email            VARCHAR(254) NOT NULL,
    role             VARCHAR(20)  NOT NULL,
    token_hash       VARCHAR(64)  NOT NULL,
    invited_by       VARCHAR(100) NOT NULL,
    invited_by_id    VARCHAR(36)  NOT NULL,
    message          TEXT,
    claim_session_id VARCHAR(36),
    created_at       BIGINT       NOT NULL,
    expires_at       BIGINT       NOT NULL,
    accepted_at      BIGINT,
    revoked_at       BIGINT,
    CONSTRAINT uq_invitation_token UNIQUE (token_hash),
    CONSTRAINT fk_invitation_shoot FOREIGN KEY (shoot_id) REFERENCES shoots (id)
);
CREATE INDEX ix_invitation_shoot ON invitations (shoot_id);
CREATE INDEX ix_invitation_email ON invitations (email);
