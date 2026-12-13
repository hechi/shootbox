-- SPDX-License-Identifier: AGPL-3.0-only
-- How ShootBox looks for one signed-in user (screen 27). One row per user, made on the first save.
CREATE TABLE user_appearance (
    user_id      VARCHAR(36) NOT NULL PRIMARY KEY,
    theme        VARCHAR(20) NOT NULL,
    accent_color VARCHAR(7),
    updated_at   BIGINT      NOT NULL,
    CONSTRAINT fk_user_appearance_user FOREIGN KEY (user_id) REFERENCES users (id)
);
