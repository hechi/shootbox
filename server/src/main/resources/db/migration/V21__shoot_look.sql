-- SPDX-License-Identifier: AGPL-3.0-only
-- The look one gallery has of its own (screen 45). A column that is NULL follows the organization's branding
-- (org_branding) or, for the title, the name of the shoot. One row per shoot, made on the first save.
CREATE TABLE shoot_looks (
    shoot_id            VARCHAR(36) NOT NULL PRIMARY KEY,
    gallery_title       VARCHAR(200),
    studio_name         VARCHAR(80),
    theme               VARCHAR(20),
    accent_color        VARCHAR(7),
    proofing_brightness INTEGER,
    show_color_profile  BOOLEAN,
    updated_at          BIGINT      NOT NULL,
    CONSTRAINT fk_look_shoot FOREIGN KEY (shoot_id) REFERENCES shoots (id)
);
