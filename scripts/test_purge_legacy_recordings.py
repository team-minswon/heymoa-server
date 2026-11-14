import contextlib
import importlib.util
import io
import json
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

spec = importlib.util.spec_from_file_location("purge", Path(__file__).with_name("purge-legacy-recordings.py"))
purge = importlib.util.module_from_spec(spec)
spec.loader.exec_module(purge)


class PurgeLegacyRecordingsTest(unittest.TestCase):
    def test_계획과_다른_버킷에서는_삭제와_검증을_시작하지_않는다(self):
        with tempfile.TemporaryDirectory() as directory:
            out = Path(directory)
            (out / "plan.json").write_text(json.dumps({"bucket": "planned"}))
            (out / "targets.txt").write_text("notes/note/sessions/part.pcm\n")
            with patch.object(purge, "BUCKET", "different"), patch.object(purge.subprocess, "run") as run:
                for action in (purge.apply, purge.verify):
                    with self.subTest(action=action.__name__), self.assertRaises(SystemExit):
                        action(out)
                run.assert_not_called()

    def test_계획한_버킷의_녹음_키만_삭제한다(self):
        with tempfile.TemporaryDirectory() as directory:
            out = Path(directory)
            key = "notes/note/sessions/part.pcm"
            (out / "plan.json").write_text(json.dumps({"bucket": "planned"}))
            (out / "targets.txt").write_text(key + "\n")

            def delete(command, **kwargs):
                self.assertEqual(command[command.index("--bucket") + 1], "planned")
                payload = Path(command[command.index("--delete") + 1].removeprefix("file://"))
                self.assertEqual(json.loads(payload.read_text())["Objects"], [{"Key": key}])
                return purge.subprocess.CompletedProcess(command, 0, stdout="{}")

            with patch.object(purge, "BUCKET", "planned"), patch.object(purge.subprocess, "run", side_effect=delete) as run:
                with contextlib.redirect_stdout(io.StringIO()):
                    purge.apply(out)
                run.assert_called_once()
            self.assertEqual(json.loads((out / "apply.json").read_text())["deleted"], 1)


if __name__ == "__main__":
    unittest.main()
