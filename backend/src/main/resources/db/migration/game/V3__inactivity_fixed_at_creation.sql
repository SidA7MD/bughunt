-- S-04 joins the limits a hunt copies when it is created (AGENTS.md section 3: budgets are fixed at hunt creation), so
-- a settings change never moves the inactivity deadline of a running hunt. Until now each action read S-04 afresh.
-- Existing hunts take the value in force, which no operation could change before updateSettings.
ALTER TABLE hunts ADD COLUMN inactivity_minutes integer CHECK (inactivity_minutes BETWEEN 10 AND 10080);

UPDATE hunts SET inactivity_minutes = coalesce((SELECT value FROM admin.settings WHERE key = 'S-04'), 60);

ALTER TABLE hunts ALTER COLUMN inactivity_minutes SET NOT NULL;
