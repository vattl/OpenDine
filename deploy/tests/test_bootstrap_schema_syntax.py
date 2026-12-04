import pathlib
import re
import unittest

ROOT = pathlib.Path.cwd()

class BootstrapSchemaSyntaxTest(unittest.TestCase):
    def test_schema_has_no_unfinished_table_alter(self):
        sql = (ROOT / "deploy/sql/init.sql").read_text(encoding="utf-8")
        without_comments = re.sub(r"(?m)^\s*--[^\n]*", "", sql)
        self.assertIsNone(re.search(r"ALTER\s+TABLE\s+`[^`]+`\s+(?=CREATE\s+TABLE)", without_comments, re.I),
                          "WI109_SCHEMA_SYNTAX: orphan ALTER TABLE before next CREATE")

