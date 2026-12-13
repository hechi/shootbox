-- SPDX-License-Identifier: AGPL-3.0-only
-- Invitations to join the team of an organization (admin or collaborator).
CREATE TABLE team_invitations (
    id            VARCHAR(36)  NOT NULL PRIMARY KEY,
    org_id        VARCHAR(36)  NOT NULL,
    email         VARCHAR(254) NOT NULL,
    role          VARCHAR(20)  NOT NULL,
    token_hash    VARCHAR(64)  NOT NULL,
    invited_by    VARCHAR(100) NOT NULL,
    invited_by_id VARCHAR(36)  NOT NULL,
    created_at    BIGINT       NOT NULL,
    expires_at    BIGINT       NOT NULL,
    accepted_at   BIGINT,
    revoked_at    BIGINT,
    CONSTRAINT uq_team_invitation_token UNIQUE (token_hash),
    CONSTRAINT fk_team_invitation_org FOREIGN KEY (org_id) REFERENCES organizations (id)
);
CREATE INDEX ix_team_invitation_org ON team_invitations (org_id);
CREATE INDEX ix_team_invitation_email ON team_invitations (email);
