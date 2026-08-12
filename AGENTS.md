# heymoa-server 에이전트용 안내

HeyMoa의 백엔드. Kotlin + Spring Boot이고 시스템의 유일한 public edge입니다.

| 무엇 | 어디 |
|---|---|
| 구조·명령어·커밋과 PR 형식 | [`CLAUDE.md`](CLAUDE.md) |
| 항상 걸리는 규칙 | [`.claude/rules/`](.claude/rules/) |
| 부를 때 읽는 절차 | [`.claude/skills/`](.claude/skills/) |

## 코드 리뷰

리뷰 방법은 skill [`code-review`](.claude/skills/code-review/SKILL.md) 하나에 있습니다.
심각도 라벨, 먼저 보는 렌즈, 지적 형식, 그림을 쓸 자리까지 거기서 정합니다.
**리뷰를 시작하기 전에 그 파일을 여세요.**

여기 사본을 두지 않습니다. v002 전까지 렌즈 표가 양쪽에 있었고 한쪽에만 항목이 추가되어,
codex와 리뷰 subagent가 같은 diff를 다르게 봤습니다.

## 한국어

사람에게 말을 거는 표면은 존댓말입니다. 이슈, PR, 커밋, 리뷰, 코드 주석이 여기 해당합니다.
`docs/` 설명 산문의 문체는 지적 대상이 아닙니다.
