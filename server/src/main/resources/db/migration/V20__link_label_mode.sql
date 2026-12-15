-- SPDX-License-Identifier: AGPL-3.0-only
-- Each share link has a name and its own mode (screens 42 to 44). Links that exist are named by their role and keep
-- the mode of their shoot.
ALTER TABLE share_links ADD COLUMN label VARCHAR(80) NOT NULL DEFAULT 'Link';
ALTER TABLE share_links ADD COLUMN mode VARCHAR(20) NOT NULL DEFAULT 'collaboration';
UPDATE share_links SET label = CASE WHEN role = 'client' THEN 'Client link' ELSE 'Team link' END;
UPDATE share_links SET mode = (SELECT s.mode FROM shoots s WHERE s.id = share_links.shoot_id);
