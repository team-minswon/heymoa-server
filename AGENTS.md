# heymoa-server 에이전트용 안내

HeyMoa의 백엔드. Kotlin + Spring Boot이고 시스템의 유일한 public edge입니다.
레포 규약(구조·명령어·커밋/PR 형식·문서 지도)은 [`CLAUDE.md`](CLAUDE.md)에, 항상 걸리는
규칙은 [`.claude/rules/`](harness/v002-2026-07-30/rules/)에 있습니다. 그대로 따르세요.

이 파일은 **코드 리뷰를 할 때 지킬 것**만 담습니다.
심각도 라벨과 먼저 보는 렌즈, 지적 형식은
[`skills/code-review`](harness/v002-2026-07-30/skills/code-review/SKILL.md)에 있습니다.

## 리뷰는 한국어 존댓말로 씁니다

명확하고 친절하게. 지적은 짧게, 근거는 구체적으로. 파일과 줄 번호를 답니다.

## 무엇부터 보나

**보안 취약점 · 예외 처리 누락 · 리소스 누수를 최우선으로** 봅니다. 그다음이 규약 위반이고,
가독성 제안은 마지막입니다.

**반드시 고쳐야 하는 것과 권장 사항을 섞지 마세요.** 둘이 같은 목록에 있으면 읽는 쪽이
무엇을 먼저 할지 모릅니다. 심각도 라벨로 가릅니다.

## 문제를 그림으로 보여주세요

흐름·구조·의존 관계가 걸린 지적은 mermaid로 그리면 한 번에 읽힙니다. 무엇이 잘못됐는지,
어디서 끊기는지를 그림에 표시해 주세요. GitHub PR 코멘트에서 그대로 렌더됩니다.

**출력 형식이 허용할 때만입니다.** 인라인 코멘트처럼 길이 제한이 있으면 다이어그램은 빼고
글로 짧게 씁니다 — 형식을 어기면서까지 그리지 마세요.

````markdown
```mermaid
sequenceDiagram
    participant C as Controller
    participant S as Service
    participant H as Handler
    C->>S: 유스케이스 호출
    S->>S: 다른 Service를 직접 호출
    Note over S: 여기가 규칙 위반입니다<br/>공유 로직은 Handler로 내려야 합니다
```
````

| 무엇을 설명하나 | 무엇으로 |
|---|---|
| 요청이 오가는 순서, 어디서 끊기는지 | `sequenceDiagram` |
| 구조·레이어·의존 방향 | `flowchart` |
| 상태가 바뀌는 규칙 | `stateDiagram-v2` |

## 지적 하나에 이 셋을 담아주세요

1. **무엇이 잘못됐나.** 한 문장으로 씁니다
2. **어떻게 터지나.** 구체적인 입력이나 상황을 씁니다. "~할 수 있다"가 아니라 "A를 보내면 B가 된다"로
3. **왜 그렇게 되나.** 코드의 어느 줄이 원인인지 짚습니다

추측이면 추측이라고 적어주세요. 확인 안 된 지적을 단정으로 쓰면 그걸 피하는 코드가 생기고,
그건 없는 함정을 피하는 구조로 남습니다.

## 이 레포에서 자주 걸리는 것

| | |
|---|---|
| 레이어 의존 | `Service → Service` 직접 호출. ArchUnit이 없어 **리뷰가 유일한 감지기**입니다 |
| 조회 경계 | 조회 DAO의 side effect, `Projections.constructor` 사용 |
| 계약 노출 | domain 모델·`Result`·`Projection`이 응답 DTO로 그대로 나가는 자리. 내부 순차 식별자가 외부로 나가는 자리(외부는 TSID) |
| 계약과 미러 | 계약을 바꿨는데 docs repo 미러가 안 움직인 자리. web이 조용히 낡습니다 |
| 테스트 명명 | `*IT` · `*E2eTest` · `*DocsTest`. `@DisplayName` 대신 backtick 한글 메서드명 |
| 빌드 산출물 | `build/api-spec/openapi3.yml`을 커밋에 넣는 자리 |
| 한국어 | 말을 거는 표면(이슈·PR·커밋·리뷰·코드 주석)은 존댓말입니다. `docs/` 설명 산문의 문체는 지적 대상이 아닙니다 |
