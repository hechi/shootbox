-- SPDX-License-Identifier: AGPL-3.0-only
-- An asset can carry any of the five color labels at once. The set is one whole number, a bit for each color:
-- red 1, yellow 2, green 4, blue 8, purple 16. These values are fixed and must never be reordered. 0 is no label.
-- Filtering for "any of these colors" is (labels & mask) <> 0, which SQLite, MariaDB and PostgreSQL all read the same way.
-- The old single `label` columns stay in place and are no longer read or written. A later migration drops them.
ALTER TABLE review_states ADD COLUMN labels INTEGER NOT NULL DEFAULT 0;
ALTER TABLE review_summary ADD COLUMN labels INTEGER NOT NULL DEFAULT 0;

UPDATE review_states SET labels = CASE label
    WHEN 'red' THEN 1
    WHEN 'yellow' THEN 2
    WHEN 'green' THEN 4
    WHEN 'blue' THEN 8
    WHEN 'purple' THEN 16
    ELSE 0
END;

UPDATE review_summary SET labels = CASE label
    WHEN 'red' THEN 1
    WHEN 'yellow' THEN 2
    WHEN 'green' THEN 4
    WHEN 'blue' THEN 8
    WHEN 'purple' THEN 16
    ELSE 0
END;
