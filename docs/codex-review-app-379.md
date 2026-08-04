# APP-379 codex 게이트 기록

`codex exec review --base dev`. 1회차, P2 1건 **반려**(이미 처리됨).

이 브랜치는 codex 앞에 **subagent 리뷰 9회전**을 거쳤다(태스크별 리뷰 7 + 수정 재리뷰 3 + 브랜치 전체 리뷰 1).
거기서 나온 것은 `.superpowers/sdd/progress.md`에 있고, 이 문서는 codex 회차만 담는다.

## R1 — P2 1건, 반려

### 1. [P2][blocking] REST 계약 미러가 함께 갱신되지 않았다 — 반려

> 이 엔드포인트들이 추가됐지만 변경에 docs repo의 REST 계약 미러가 포함되지 않았습니다.
> 이 상태로 병합하면 미러에서 생성하는 웹 클라이언트에는 역할 변경·추방 API가 없어
> 해당 기능을 호출할 수 없으므로 (…) `rules/api-contract.md:36-44`

**규칙 인용은 정확하고 걱정도 맞다. 다만 이미 처리됐다** — codex는 이 레포의 diff만 보므로
다른 저장소의 커밋을 알 수 없다.

미러는 **서버 PR보다 먼저** 갔다. 순서가 반대면 배포 창 동안 web이 낡은 계약으로 코드를
생성한다는 것이 `pr-flow`가 정한 이유다.

| | |
|---|---|
| docs repo 커밋 | `team-minswon/docs@602a288` (main, push 완료) |
| 기준 서버 SHA | `21c6811` (이 브랜치 HEAD) |
| 파일 | `develop/MVP2/contracts/openapi3-server.yml` |
| 규모 | 경로 38 → **40**, operation 49 → **52**, schema 49 → **50** |
| 함께 갱신 | `develop/MVP2/interfaces/api-registry.md`(규모·갱신일·APP-379 요약), `develop/MVP2/contracts/INDEX.md`(public 경로 수) |

미러 위치는 외우지 않고 docs repo `main`의 `INDEX.md` → `develop/MVP2/interfaces/api-registry.md`로
확인해 움직였다. 그 파일이 복사 방향의 정본이다.

**web 사본(`heymoa-web/openapi3.yml`)은 아직이다.** 그건 APP-380의 착수 절차이고, registry의
그 행도 일부러 그대로 뒀다 — 아직 사실이 아니기 때문이다.
