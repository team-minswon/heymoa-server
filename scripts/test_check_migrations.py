import unittest

from check_migrations import statements, violations

LOCK = "SET LOCAL lock_timeout = '5s';\n"


class CheckMigrationsTest(unittest.TestCase):
    def test_breaking_changes_need_contract_mark(self):
        for sql in (
            "ALTER TABLE notes DROP COLUMN title;",
            "ALTER TABLE notes ADD COLUMN a int, DROP title;",
            "DROP TABLE IF EXISTS notes;",
            "ALTER TABLE notes RENAME COLUMN a TO b;",
            "alter table notes\n  alter column a\n  type bigint;",
            "ALTER TABLE notes ALTER a SET DATA TYPE bigint;",
            "ALTER TABLE notes ALTER COLUMN a SET NOT NULL;",
            "DO $$ BEGIN ALTER TABLE notes DROP COLUMN title; END $$;",
        ):
            with self.subTest(sql):
                self.assertEqual(len(violations(LOCK + sql)), 1)
                self.assertEqual(violations(LOCK + sql, contract_allowed=True), [])

    def test_expanding_changes_pass(self):
        for sql in (
            "ALTER TABLE notes ADD COLUMN a int;",
            "ALTER TABLE notes DROP CONSTRAINT ck_a;",
            "ALTER TABLE notes ALTER COLUMN a DROP NOT NULL;",
            "-- DROP TABLE notes;\nALTER TABLE notes ADD COLUMN b text DEFAULT 'DROP TABLE x';",
        ):
            with self.subTest(sql):
                self.assertEqual(violations(LOCK + sql), [])

    def test_index_blocks_only_existing_tables(self):
        self.assertEqual(len(violations(LOCK + "CREATE UNIQUE INDEX i ON notes (a);")), 1)
        self.assertEqual(len(violations(LOCK + "CREATE INDEX i ON notes (a);", contract_allowed=True)), 1)
        self.assertEqual(violations("CREATE INDEX CONCURRENTLY i ON notes (a);"), [])
        self.assertEqual(violations("CREATE TABLE t (a int NOT NULL); CREATE INDEX i ON t (a);"), [])

    def test_lock_timeout_is_required_first_and_local(self):
        sql = "ALTER TABLE notes ADD COLUMN a int;"
        self.assertEqual(len(violations(sql)), 1)
        self.assertEqual(len(violations("SET lock_timeout = '5s';" + sql)), 1)
        self.assertEqual(len(violations(sql + LOCK)), 1)
        self.assertEqual(violations("INSERT INTO notes VALUES (1);"), [])

    def test_statements_ignore_semicolons_in_strings(self):
        self.assertEqual(statements("SELECT 'a;b'; SELECT 1"), ["SELECT ''", "SELECT 1"])


if __name__ == "__main__":
    unittest.main()
