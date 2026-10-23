#!/usr/bin/env python3
"""server 에서 지워졌는데 ai 체크포인트에 남은 채팅을 `CHAT_DELETED` 재발행으로 한 번 정리한다(APP-1416).

    scripts/republish-orphan-chat-deletions.py count   # 남은 채팅 thread 수만 센다. 아무것도 안 쓴다(기본)
    scripts/republish-orphan-chat-deletions.py apply   # 그 chat id 마다 server 아웃박스에 CHAT_DELETED 를 쓴다
    scripts/republish-orphan-chat-deletions.py verify  # 다시 센다. 아웃박스가 다 나간 뒤 0 이어야 한다

생긴 까닭: APP-1379(ai 가 CHAT_DELETED 를 소비) 전에 server 가 지운 채팅의 체크포인트가 ai 에 남았다. 지금은 대화를 지우는 길이
하나(APP-1415)라 새로 생기지 않는다.

- 채팅 thread = ai `checkpoints`·`checkpoint_blobs`·`checkpoint_writes` 의 `thread_id` 중 TSID(Crockford base32 13자, I·L·O·U
  없음)인 것. ai 는 TSID 가 아닌 chatId 를 거절해 DLQ 로 보내므로 재발행 대상에서 뺀다. 회의 연결 그래프의 thread(`{noteId}:{이름}`)도
  안 센다. 그 밖의 thread(시험용 probe 등)는 「TSID 아닌 thread」로 따로 출력한다 — 재발행으로는 못 지우고 사람이 판단한다.
- 남은 채팅 = 그 thread 중 server `agent_chats` 에 없는 것. 채팅 행은 첫 체크포인트보다 먼저 생기므로 만드는 중인 채팅과 헷갈리지 않는다.
- apply 는 server DB 한 트랜잭션에서 넣고, 같은 chat id 로 PENDING 인 CHAT_DELETED 가 이미 있으면 건너뛴다. ai 소비는 멱등이라 두 번
  돌려도 해가 없다(체크포인트 삭제·펜스 닫기).

환경: psql 표준 변수(PGHOST·PGPORT·PGUSER·PGPASSWORD). DB 이름은 SERVER_DB(기본 postgres)·AI_DB(기본 heymoa_ai). count·verify 와
apply 의 읽기는 `default_transaction_read_only=on` 세션이고, 쓰기는 apply 의 server 아웃박스 INSERT 하나뿐이다.
"""

import argparse
import os
import re
import subprocess
import sys

SERVER_DB = os.environ.get("SERVER_DB", "postgres")
AI_DB = os.environ.get("AI_DB", "heymoa_ai")
TSID_CHARS = "[0-9A-HJKMNP-TV-Z]"
TSID = re.compile(rf"^{TSID_CHARS}{{13}}$")

AI_THREADS_SQL = """
SELECT thread_id FROM checkpoints UNION SELECT thread_id FROM checkpoint_blobs UNION SELECT thread_id FROM checkpoint_writes
"""
# 회의 연결 그래프의 thread 다(ai `live/link/threads.py`). 채팅이 아니다
NOTE_LINK = re.compile(rf"^{TSID_CHARS}{{13}}:")
SERVER_CHATS_SQL = "SELECT id FROM agent_chats"


def query(database: str, sql: str, read_only: bool = True) -> list[str]:
    env = dict(os.environ, PGDATABASE=database)
    if read_only:
        env["PGOPTIONS"] = "-c default_transaction_read_only=on"
    out = subprocess.run(
        ["psql", "-X", "-A", "-t", "-v", "ON_ERROR_STOP=1", "-c", sql],
        check=True, capture_output=True, text=True, env=env,
    ).stdout
    return [line for line in out.splitlines() if line]


def scan() -> tuple[list[str], list[str]]:
    """(server 에 없는 채팅 thread, TSID 가 아닌 thread)."""
    threads = set(query(AI_DB, AI_THREADS_SQL))
    chat_threads = {t for t in threads if TSID.match(t)}
    other = sorted(t for t in threads - chat_threads if not NOTE_LINK.match(t))
    chats = set(query(SERVER_DB, SERVER_CHATS_SQL))
    return sorted(chat_threads - chats), other


def insert_sql(chat_ids: list[str]) -> str:
    assert all(TSID.match(i) for i in chat_ids), "TSID 모양이 아닌 id 가 섞였다"
    values = ",\n".join(f"('{i}')" for i in chat_ids)
    # 페이로드는 server 의 AgentChatDeletionHandler 와 같은 모양이다: {chatId, deletedAt(오프셋 있는 ISO-8601)}
    return f"""
BEGIN;
INSERT INTO outbox_events (event_type, aggregate_id, payload, status, next_attempt_at, created_at, updated_at)
SELECT 'CHAT_DELETED', c.id,
       jsonb_build_object('chatId', c.id, 'deletedAt', to_char(now() AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"')),
       'PENDING', now(), now(), now()
FROM (VALUES {values}) AS c(id)
WHERE NOT EXISTS (SELECT 1 FROM outbox_events o
                  WHERE o.event_type = 'CHAT_DELETED' AND o.aggregate_id = c.id AND o.status = 'PENDING')
  AND NOT EXISTS (SELECT 1 FROM agent_chats a WHERE a.id = c.id);
COMMIT;
"""


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("mode", nargs="?", choices=["count", "apply", "verify"], default="count")
    mode = parser.parse_args().mode

    found, other = scan()
    print(f"server 에 없는 채팅 thread: {len(found)}")
    print(f"TSID 아닌 thread(재발행 대상 아님): {len(other)}" + "".join(f"\n  {t}" for t in other))
    if mode == "verify":
        sys.exit(0 if not found else 1)
    if mode == "count" or not found:
        return
    out = query(SERVER_DB, insert_sql(found), read_only=False)
    print("\n".join(out))


if __name__ == "__main__":
    main()
