# drop 사유 AGENDA_OUT_OF_WINDOW 수용 — 구현 순서

- 이슈: [APP-635](https://linear.app/minswon/issue/APP-635)
- spec: docs `main:projects/_미분류/APP-635/spec.md`
- APP 브랜치: `fix/app-635/agenda-drop-reason` ← `dev` (c16da0a4)
- 병합: `dev` 로 squash (`[APP-635] …` 커밋 하나). 프로젝트 브랜치 없음
- 검증: `./gradlew spotlessCheck build`, `./gradlew clean openapi3` → docs `contracts/specs/openapi3-server.yml` 미러

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 발행한 약속과 어긋나나 | `POST /internal/v1/notes/{noteId}/transcript-analysis-runs/{runId}` 의 `drops[]` enum 에 값 하나가 늘어난다. ai 는 이미 이 값을 보내고 있으므로(APP-577) server 가 따라가는 쪽이다. 내부 경로라 web 사본에는 없다 |
| 실측 | 근거가 실제인가 | 2026-09-15 11:08Z 운영 400 로그 한 건, ai lane `BLOCKED_CONTRACT`. 양쪽 enum 전수 대조에서 어긋난 값은 이것 하나 |
| 경계 | 이 값을 읽는 곳 | `TranscriptAnalysisRun.dropReasons`(문자열 배열 저장), `TranscriptAnalysisRunQueryDaoImpl` 의 `SEMANTIC_UNIT_LIMIT` 포화 판정(이 값은 안 본다), `ExposedEnumContractTest`, `proposal-schemas.yml` |
| 되돌리기 | 복구 비용 | 코드 revert. 이미 저장된 `AGENDA_OUT_OF_WINDOW` 행은 문자열이라 남지만 옛 코드는 읽을 때 enum 으로 바꾸지 않는다 |

## 건드리는 것

| 파일 | 지금 | 뒤 |
|---|---|---|
| `proposal/domain/TranscriptAnalysisDropReason.kt` | 11개 | `AGENDA_OUT_OF_WINDOW` 추가(ai `DropReason` 과 같은 순서로 마지막) |
| `support/docs/ExposedEnumContractTest.kt` | 11개 목록 | 12개 |
| `src/test/resources/openapi/proposal-schemas.yml` | `DropReason` enum 11개 | 12개 |

## 순서

1. `ExposedEnumContractTest`·`proposal-schemas.yml` 을 먼저 고쳐 빨간 것을 본다.
2. enum 에 값을 넣어 초록.
3. `./gradlew spotlessCheck build`, `./gradlew clean openapi3` → 경로 수 확인 → docs 미러.
4. PR → codex 검토 → squash. 배포 뒤 ai DB 에서 `0RMCME3Z1D0ZZ` lane 을 `ACTIVE` 로 되돌린다(이슈 「운영 복구」).
