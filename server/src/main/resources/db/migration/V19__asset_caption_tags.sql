-- SPDX-License-Identifier: AGPL-3.0-only
-- A caption (text for clients) and tags (a JSON array of words, for the team) on each file, like shoots.tags.
ALTER TABLE assets ADD COLUMN caption VARCHAR(1000);
ALTER TABLE assets ADD COLUMN tags TEXT NOT NULL DEFAULT '[]';
