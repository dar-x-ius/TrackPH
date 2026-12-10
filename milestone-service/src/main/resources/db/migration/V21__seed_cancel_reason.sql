-- The seeded cancelled project predates cancel_reason (V12), so it showed as cancelled with no reason given.
-- Its description already says why, so the reason just repeats that.
UPDATE projects
SET cancel_reason = 'Shelved after the feasibility study; the budget was reallocated.'
WHERE name = 'Elevated Busway Extension' AND status = 'CANCELLED' AND cancel_reason IS NULL;
