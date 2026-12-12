-- SPDX-License-Identifier: AGPL-3.0-only
-- How the galleries of an organization look to clients (screen 16). One row per organization, made on first save.
CREATE TABLE org_branding (
    org_id              VARCHAR(36) NOT NULL PRIMARY KEY,
    theme               VARCHAR(20) NOT NULL,
    accent_color        VARCHAR(7),
    studio_name         VARCHAR(80),
    proofing_brightness INTEGER     NOT NULL,
    show_color_profile  BOOLEAN     NOT NULL,
    soft_proof          BOOLEAN     NOT NULL,
    clients_set_theme   BOOLEAN     NOT NULL,
    updated_at          BIGINT      NOT NULL,
    CONSTRAINT fk_branding_org FOREIGN KEY (org_id) REFERENCES organizations (id)
);
