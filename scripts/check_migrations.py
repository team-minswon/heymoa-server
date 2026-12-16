"""새로 추가된 마이그레이션이 직전 버전 서버를 깨뜨리는지 봅니다. 규칙은 harness/rules/data-migration.md 에 있습니다.

사용: check_migrations.py [--contract-reason <근거>] <새 마이그레이션 파일>...
"""

import argparse
import pathlib
import re
import sys

NAME = r'(?:IF\s+(?:NOT\s+)?EXISTS\s+)?(?:ONLY\s+)?("?[\w.]+"?)'
CONTRACT = {
    "컬럼 삭제(DROP COLUMN)": r"\bALTER\s+TABLE\b.*\bDROP\s+(?!CONSTRAINT\b|DEFAULT\b|NOT\s+NULL\b|EXPRESSION\b|IDENTITY\b)",
    "테이블 삭제(DROP TABLE)": r"\bDROP\s+TABLE\b",
    "이름 변경(RENAME)": r"\bALTER\s+(?:TABLE|TYPE|VIEW)\b.*\bRENAME\b",
    "컬럼 타입 변경(ALTER ... TYPE)": r"\bALTER\s+TABLE\b.*\bALTER\s+(?:COLUMN\s+)?\S+\s+(?:SET\s+DATA\s+)?TYPE\b",
    "NOT NULL 추가(SET NOT NULL)": r"\bSET\s+NOT\s+NULL\b",
}
TOKENS = re.compile(
    r"--[^\n]*|/\*.*?\*/|(?P<dollar>\$\w*\$).*?(?P=dollar)|'(?:[^']|'')*'|;|[^-/$';]+|.", re.S
)


def statements(sql: str) -> list[str]:
    """주석을 걷고 문자열을 비운 뒤 문장으로 나눕니다. DO 블록의 본문은 검사하도록 남깁니다."""
    found, current = [], ""
    for match in TOKENS.finditer(sql):
        token = match.group()
        if token == ";":
            found.append(current)
            current = ""
        elif token.startswith(("--", "/*")):
            current += " "
        elif match.group("dollar"):
            size = len(match.group("dollar"))
            found.extend(statements(token[size:-size]))
        else:
            current += "''" if token.startswith("'") else token
    found.append(current)
    return [" ".join(s.split()) for s in found if s.strip()]


def violations(sql: str, contract_allowed: bool = False) -> list[str]:
    parsed = statements(sql)
    created = {
        m.group(1).strip('"').lower()
        for s in parsed
        if (m := re.search(rf"\bCREATE\s+(?:UNLOGGED\s+)?TABLE\s+{NAME}", s, re.I))
    }

    def on_existing_table(pattern: str, statement: str) -> bool:
        m = re.search(rf"{pattern}\s+{NAME}", statement, re.I)
        return bool(m) and m.group(1).strip('"').lower() not in created

    found = []
    locks = False
    for s in parsed:
        alters = on_existing_table(r"\bALTER\s+TABLE", s)
        drops = re.search(r"\bDROP\s+TABLE\b|\bALTER\s+TYPE\b", s, re.I)
        index = re.search(r"\bCREATE\s+(?:UNIQUE\s+)?INDEX\b", s, re.I)
        blocking_index = (
            index
            and not re.search(r"\bINDEX\s+CONCURRENTLY\b", s, re.I)
            and on_existing_table(r"\bON", s[index.end() :])
        )
        locks = locks or alters or bool(drops) or bool(blocking_index)
        if blocking_index:
            found.append(f"CONCURRENTLY 없는 CREATE INDEX: {s[:100]}")
        if contract_allowed or not (alters or drops):
            continue
        found += [f"{what}: {s[:100]}" for what, p in CONTRACT.items() if re.search(p, s, re.I)]
    if locks and not re.match(r"SET LOCAL lock_timeout\b", parsed[0], re.I):
        found.append("기존 테이블을 잠그는데 첫 문장이 SET LOCAL lock_timeout 이 아닙니다")
    return found


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--contract-reason", default="")
    parser.add_argument("files", nargs="*", type=pathlib.Path)
    args = parser.parse_args()
    failed = False
    for path in args.files:
        for violation in violations(path.read_text(), bool(args.contract_reason.strip())):
            failed = True
            print(f"::error file={path}::{violation}")
    if failed:
        print("harness/rules/data-migration.md 의 「직전 버전 서버와 같이 돌 수 있게 나눕니다」를 보세요.")
    return int(failed)


if __name__ == "__main__":
    sys.exit(main())
