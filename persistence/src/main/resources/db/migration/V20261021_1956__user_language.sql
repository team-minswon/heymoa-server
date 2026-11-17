ALTER TABLE users
  ADD COLUMN language VARCHAR(2),
  ADD CONSTRAINT ck_users_language CHECK (language IN ('ko', 'en'));

ALTER TABLE desktop_auth_flows
  ADD COLUMN language VARCHAR(2),
  ADD CONSTRAINT ck_desktop_auth_flows_language CHECK (language IN ('ko', 'en'));
