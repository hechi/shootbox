-- SPDX-License-Identifier: AGPL-3.0-only
-- A shoot without a cover gets its oldest file that is ready. From now on the server does this itself.
UPDATE shoots
SET cover_asset_id = (
    SELECT a.id FROM assets a
    WHERE a.shoot_id = shoots.id AND a.state = 'ready'
    ORDER BY a.created_at, a.id
    LIMIT 1
)
WHERE cover_asset_id IS NULL;
