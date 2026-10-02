# APP-841 확정된 검토본 거절 코드 분리 — 구현 계획

- spec: docs `a796372` — `projects/PRO-34-회의-결과-확정과-프로젝트-연결/spec/APP-841/spec.md`
- 브랜치: `fix/app-841/confirmed-review-code` (base `origin/dev` `6ccf5235`)
- 검증: `./gradlew spotlessCheck build`, 계약을 고쳤으므로 `./gradlew clean openapi3`

## 순서 (시험 먼저, 빨간 것을 본 뒤 고친다)

1. **API 시험** — `MeetingReviewControllerApiTest`: 확정된 검토본(`fixtures.approvedNodes`)에 항목 추가·수정 → 409 `MEETING_REVIEW_CONFIRMED`. 확정 전 검토본의 낡은 판·항목 판은 409 `MEETING_REVIEW_CONFLICT` 그대로.
2. **구현** — `MeetingReviewConfirmedException`(`analysis/application/exception/`), `MeetingReview.requireEditable` 이 던진다. `GlobalExceptionHandler` 매핑, `AppErrorType.MEETING_REVIEW_CONFIRMED(409)`.
3. **계약** — `MeetingReviewControllerDocsTest` 409 예시에 확정 거절 한 건. `./gradlew clean openapi3` 결과를 docs 미러와 diff(쓰기는 마감 단계).
4. **전체 검증** — `./gradlew spotlessCheck build`.

## 건드리지 않는 것

`ApproveMeetingReviewHandler` 재요청 수렴 경로, 호출 쪽(`add`·`replace`·`approve`·`linkTask`), 요청·응답 스키마.
