# 문서를 쓰는 자리

| 어디 | 무엇 | 수명 |
|---|---|---|
| `docs/superpowers/specs/` | brainstorming 산출물 (설계) | 작업과 함께 굳습니다 |
| `docs/superpowers/plans/` | writing-plans 산출물 (계획) | 작업과 함께 굳습니다 |
| `docs/codex-review-app-N.md` | 그 이슈의 codex 리뷰 기록 | 안 고칩니다 |
| `src/test/kotlin/com/heymoa/support/docs/AGENTS.md` (와 그 아래 `asyncapi/`) | 문서화 테스트를 어떻게 쓰나 | 지원 코드가 바뀌면 같이 고칩니다 |

**`specs/`·`plans/`의 파일명은 `YYYY-MM-DD-app-N-slug.md`입니다.** 이슈 번호를 빼지 않습니다 —
빼면 나중에 이 문서가 어느 작업의 산출물인지 git log를 뒤져야 알 수 있습니다. 실제로 초기
문서 여럿이 번호 없이 쌓여 되짚어야 했습니다. 문서 하나가 이슈 여럿에 걸치면 **먼저 만든
이슈 번호**를 씁니다.

리뷰 기록은 여기 안 걸립니다 — `docs/codex-review-app-N.md` 그대로 씁니다.

heymoa-ai의 `docs/issues/APP-N-slug/`로 통일하지 않았습니다 — 옮기면 마이그레이션만 생깁니다.

## 어디에 안 넣나

- **계약 원본을 `docs/`에 복사하지 않습니다.** 공용 계약의 자리는 docs repo(`../docs`)이고 진입점은 그 레포 `origin/main`의 `INDEX.md`입니다. 서비스별 설계·계획만 이 레포에 둡니다.
- 중첩 `AGENTS.md` 둘의 내용을 rule이나 skill로 끌어올리지 않습니다. 이미 그 디렉토리에서 일할 때 읽히는 자리에 있고, 올리면 "저것을 읽어라"만 하는 얇은 래퍼가 되어 같은 사실이 두 곳에 생깁니다. rule [`api-contract`](api-contract.md)에 링크 한 줄만 둡니다.
- 코드가 원본인 값(경로·이름·명령어)을 문서에 옮기지 않습니다. 기준만 쓰고 원본을 링크합니다.
- 하네스 안(`harness/`)에 설계 문서를 쓰지 않습니다. 하네스는 지시이고 설계는 `docs/`입니다.
