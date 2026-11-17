UPDATE workspaces
SET name = COALESCE(NULLIF(btrim(regexp_replace(name, E'[[:cntrl:]\u0085\u2028\u2029]+', ' ', 'g')), ''), name)
WHERE name ~ E'[[:cntrl:]\u0085\u2028\u2029]';

UPDATE projects
SET name = COALESCE(NULLIF(btrim(regexp_replace(name, E'[[:cntrl:]\u0085\u2028\u2029]+', ' ', 'g')), ''), name)
WHERE name ~ E'[[:cntrl:]\u0085\u2028\u2029]';

UPDATE notes
SET title = COALESCE(NULLIF(btrim(regexp_replace(title, E'[[:cntrl:]\u0085\u2028\u2029]+', ' ', 'g')), ''), title)
WHERE title ~ E'[[:cntrl:]\u0085\u2028\u2029]';

UPDATE agent_chats
SET title = COALESCE(NULLIF(btrim(regexp_replace(title, E'[[:cntrl:]\u0085\u2028\u2029]+', ' ', 'g')), ''), title)
WHERE title ~ E'[[:cntrl:]\u0085\u2028\u2029]';
