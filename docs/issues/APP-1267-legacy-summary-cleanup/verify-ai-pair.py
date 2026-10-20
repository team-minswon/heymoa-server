import importlib
import json
from pathlib import Path
import sys

server_root, ai_root = map(Path, sys.argv[1:])
sys.path.insert(0, str(ai_root / "src"))
module = importlib.import_module("heymoa.infrastructure.server.schemas.note_summary")
assert Path(module.__file__).is_relative_to(ai_root)
payload = json.loads((server_root / "build/pair/legacy-summary.json").read_text())
data = payload["data"]
parsed = module.NoteReviewSummaryBody.model_validate(data).to_summary()
assert "옛 설명 첫 줄\n둘째 줄" in parsed.overview
without_legacy = json.loads(json.dumps(data))
without_legacy.pop("topics", None)
for agenda in without_legacy["agendas"]:
    for field in ("sentences", "agendaItemId", "centerItemId", "alsoItemIds"):
        agenda.pop(field, None)
assert module.NoteReviewSummaryBody.model_validate(without_legacy).to_summary() == parsed
result = {"consumer": str(module.__file__), "producer": "real test-server HTTP response", "compatibility": "PASS", "legacy_fields_omitted": "PASS", "scope": "parser and preserved narrative; no model call"}
(server_root / "build/pair/ai-pair.json").write_text(json.dumps(result, ensure_ascii=False, indent=2))
print(json.dumps(result, ensure_ascii=False))
