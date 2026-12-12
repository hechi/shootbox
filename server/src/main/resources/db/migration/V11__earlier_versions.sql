-- SPDX-License-Identifier: AGPL-3.0-only
-- Whether clients see the earlier versions of a file, or only the newest one shown to them.
ALTER TABLE assets ADD COLUMN earlier_versions_visible BOOLEAN DEFAULT TRUE NOT NULL;
