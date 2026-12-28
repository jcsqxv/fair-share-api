-- A blank category used to be saved as an empty string, which reads as a category of its own. An expense
-- without a category has none, as recurring expenses already do.
UPDATE expenses
SET category = NULL
WHERE category = '';
