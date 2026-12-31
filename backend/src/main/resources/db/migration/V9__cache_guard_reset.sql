-- The entity guard now reads non-ASCII digits, "am"/"pm", comparison signs and what "from" refers to, and
-- the cache key covers every request parameter. Entries stored before have fingerprints without these
-- details, so a semantic lookup could still match one wrongly. The cache is only an optimisation: drop them.
DELETE FROM cache_entries;
