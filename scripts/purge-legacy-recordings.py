#!/usr/bin/env python3
"""화자 분리 직후 삭제(APP-1374) 전에 쌓인 회의 녹음을 한 번 지운다.

    scripts/purge-legacy-recordings.py plan   --out DIR   # 지울 키를 정해 DIR/targets.txt 에 쓴다. 아무것도 안 지운다
    scripts/purge-legacy-recordings.py apply  --out DIR   # DIR/targets.txt 의 키만 지운다
    scripts/purge-legacy-recordings.py verify --out DIR   # 대상 키가 남았는지, share-mails/ 개수가 그대로인지 본다

대상은 녹음 접두어 둘(`notes/{noteId}/sessions/`, `notes/{noteId}/merged/`)뿐이다. `share-mails/`·`notes/warmup/`·그 밖의 키는
보지도 않는다. 노트 판정은 DB 기준이다(읽기 전용 세션으로만 연다).

- 지운다: 화자 분리 잡이 결과를 받은 종료 회의 / 잡 없이 하루 넘게 지난 종료 회의 / DB 에 없는 노트(지운 노트의 남은 조각)
- 남긴다: 시작 전·진행 중·중지 회의, 결과를 기다리는 잡, 끝난 지 하루가 안 된 잡 없는 회의(늦은 봉인이 잡을 만들 수 있다)

S3 를 먼저 나열하고 DB 를 나중에 읽는다. 조각은 노트 행이 생긴 뒤에만 올라가므로, 나열된 키의 노트가 DB 에 없으면 그 사이 지워진 것이다.

환경: AWS_PROFILE(기본 heymoa)·AWS_REGION(기본 ap-northeast-2)·BUCKET(기본 heymoa-audio), psql 표준 변수(PGHOST·PGPORT·PGUSER·
PGPASSWORD·PGDATABASE). DB 접속은 `default_transaction_read_only=on` 을 이 스크립트가 강제한다.
"""

import argparse
import json
import os
import re
import subprocess
import sys
import tempfile
from collections import Counter
from pathlib import Path

BUCKET = os.environ.get("BUCKET", "heymoa-audio")
AWS = ["aws", "--profile", os.environ.get("AWS_PROFILE", "heymoa"), "--region", os.environ.get("AWS_REGION", "ap-northeast-2")]
RECORDING = re.compile(r"^notes/(?!warmup/)([^/]+)/(sessions|merged)/")
DELETE_BATCH = 1000

NOTES_SQL = """
SELECT n.id, n.meeting_status,
       COALESCE(n.meeting_ended_at < now() - interval '1 day', false),
       j.id IS NOT NULL, COALESCE(j.outcome IS NOT NULL, false)
FROM notes n LEFT JOIN diarization_jobs j ON j.note_id = n.id
"""


def list_objects(prefix: str) -> list[dict]:
    out = subprocess.run(
        AWS + ["s3api", "list-objects-v2", "--bucket", BUCKET, "--prefix", prefix, "--output", "json"],
        check=True, capture_output=True, text=True,
    ).stdout
    return (json.loads(out) if out.strip() else {}).get("Contents", [])


def read_notes() -> dict[str, tuple]:
    env = dict(os.environ, PGOPTIONS="-c default_transaction_read_only=on")
    out = subprocess.run(
        ["psql", "-X", "-A", "-t", "-F", "\t", "-v", "ON_ERROR_STOP=1", "-c", NOTES_SQL],
        check=True, capture_output=True, text=True, env=env,
    ).stdout
    notes = {}
    for line in out.splitlines():
        note_id, status, ended_long_ago, has_job, concluded = line.split("\t")
        notes[note_id] = (status, ended_long_ago == "t", has_job == "t", concluded == "t")
    return notes


def verdict(note) -> str:
    if note is None:
        return "delete:note_gone"
    status, ended_long_ago, has_job, concluded = note
    if status != "ENDED":
        return f"keep:{status.lower()}"
    if has_job:
        return "delete:diarization_concluded" if concluded else "keep:diarization_pending"
    return "delete:ended_without_job" if ended_long_ago else "keep:ended_recently"


def plan(out: Path) -> None:
    objects = [o for o in list_objects("notes/") if RECORDING.match(o["Key"])]
    share_mails = len(list_objects("share-mails/"))
    notes = read_notes()
    by_note = {}
    for o in objects:
        by_note.setdefault(RECORDING.match(o["Key"]).group(1), []).append(o)
    targets, reasons, keys_by_reason, bytes_by_reason = [], Counter(), Counter(), Counter()
    for note_id, objs in by_note.items():
        reason = verdict(notes.get(note_id))
        reasons[reason] += 1
        keys_by_reason[reason] += len(objs)
        bytes_by_reason[reason] += sum(o["Size"] for o in objs)
        if reason.startswith("delete:"):
            targets += [o["Key"] for o in objs]
    out.mkdir(parents=True, exist_ok=True)
    (out / "targets.txt").write_text("".join(k + "\n" for k in sorted(targets)))
    summary = {
        "bucket": BUCKET,
        "recordingObjects": len(objects),
        "targetObjects": len(targets),
        "targetBytes": sum(bytes_by_reason[r] for r in bytes_by_reason if r.startswith("delete:")),
        "shareMailObjects": share_mails,
        "notesByReason": dict(reasons),
        "objectsByReason": dict(keys_by_reason),
        "bytesByReason": dict(bytes_by_reason),
    }
    (out / "plan.json").write_text(json.dumps(summary, ensure_ascii=False, indent=2))
    print(json.dumps(summary, ensure_ascii=False, indent=2))


def apply(out: Path) -> None:
    planned = json.loads((out / "plan.json").read_text())
    if planned["bucket"] != BUCKET:
        sys.exit("계획한 버킷과 현재 BUCKET이 다릅니다. 멈춥니다.")
    targets = [k for k in (out / "targets.txt").read_text().splitlines() if k]
    if any(not RECORDING.match(k) for k in targets):
        sys.exit("녹음 접두어 밖의 키가 대상에 있습니다. 멈춥니다.")
    deleted, errors = 0, []
    for i in range(0, len(targets), DELETE_BATCH):
        batch = targets[i:i + DELETE_BATCH]
        with tempfile.NamedTemporaryFile("w", suffix=".json", delete=False) as f:
            json.dump({"Objects": [{"Key": k} for k in batch], "Quiet": True}, f)
        try:
            res = subprocess.run(
                AWS + ["s3api", "delete-objects", "--bucket", BUCKET, "--delete", f"file://{f.name}", "--output", "json"],
                check=True, capture_output=True, text=True,
            ).stdout
        finally:
            os.unlink(f.name)
        batch_errors = (json.loads(res) if res.strip() else {}).get("Errors", [])
        errors += batch_errors
        deleted += len(batch) - len(batch_errors)
    result = {"targetObjects": len(targets), "deleted": deleted, "errors": len(errors), "errorCodes": dict(Counter(e.get("Code") for e in errors))}
    (out / "apply.json").write_text(json.dumps(result, ensure_ascii=False, indent=2))
    print(json.dumps(result, ensure_ascii=False, indent=2))


def verify(out: Path) -> None:
    targets = set(k for k in (out / "targets.txt").read_text().splitlines() if k)
    planned = json.loads((out / "plan.json").read_text())
    if planned["bucket"] != BUCKET:
        sys.exit("계획한 버킷과 현재 BUCKET이 다릅니다. 멈춥니다.")
    remaining = [o["Key"] for o in list_objects("notes/") if o["Key"] in targets]
    result = {
        "targetsRemaining": len(remaining),
        "shareMailObjectsBefore": planned["shareMailObjects"],
        "shareMailObjectsNow": len(list_objects("share-mails/")),
    }
    (out / "verify.json").write_text(json.dumps(result, ensure_ascii=False, indent=2))
    print(json.dumps(result, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("mode", choices=["plan", "apply", "verify"])
    parser.add_argument("--out", type=Path, required=True)
    args = parser.parse_args()
    {"plan": plan, "apply": apply, "verify": verify}[args.mode](args.out)
