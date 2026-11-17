ALTER TABLE notes ADD COLUMN language VARCHAR(2) CHECK (language IN ('ko', 'en'));
