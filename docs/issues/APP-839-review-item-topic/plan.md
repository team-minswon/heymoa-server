# APP-839 회의 검토본 항목의 주제 소속 — 구현 계획

- spec: docs `docs/app-839/review-item-topic` @ `7dda4ac` — `projects/PRO-34-회의-결과-확정과-프로젝트-연결/spec/APP-839/spec.md`
- 브랜치: `fix/app-839/review-item-topic` (base `origin/dev` `13f54d06`)
- 검증: `./gradlew spotlessCheck build`, 계약을 고쳤으므로 `./gradlew clean openapi3`

## 순서 (테스트를 먼저 쓰고 빨간 것을 본 뒤 고친다)

1. **요약 조립 단위 시험** — `MeetingReviewSummaryFactoryTest`: 사람 추가 항목(`originalProposalRef=null`, `topicOrdinal=N`)이 그 클러스터 `members` 의 AI 멤버 뒤에 `uncertain=false` 로 붙고, 번호가 없거나 다른 주제면 안 붙는다. 헬퍼 `reviewItem` 이 `topicOrdinal` 을 받게 넓힌다. → `MeetingReviewItem.topicOrdinal`(기본값 null), `MeetingReviewSummaryFactory` 병합.
2. **저장·거절 통합 시험** — `MeetingReviewIT`: `topicOrdinal` 이 요약의 클러스터에 있으면 저장되고 요약 조회에 반영, 없는 번호·SUCCEEDED 가 아닌 요약이면 `MeetingReviewInvalidException(TOPIC_UNKNOWN)` 이고 저장되지 않는다. → `MeetingReviewRejectReason.TOPIC_UNKNOWN`, `AddMeetingReviewItemService`(최신 분석 요청의 SUMMARY 를 `MeetingSummaryReader` 로 읽음, `topicOrdinal != null` 일 때만), `MeetingReviewItemRecord`(`topic_ordinal`, `updatable=false`), 마이그레이션 `V20261002_1411__meeting_review_item_topic_ordinal.sql`(널 허용 컬럼).
3. **API 시험** — `MeetingReviewControllerApiTest`: POST items 에 `topicOrdinal` 을 실어 201, 이어 `GET /summary` 의 그 주제 `members` 에 항목, 없는 번호는 400. → `AddMeetingReviewItemRequest.topicOrdinal`(선택), `MeetingReviewController` 인자 전달.
4. **문서 시험·계약** — `MeetingReviewControllerDocsTest`(목 인자 8→9)·`MeetingReviewDocumentation.add()` 에 선택 필드 `topicOrdinal`, 요약 응답 `members` 설명에 사람 추가 항목 포함을 적는다. `./gradlew clean openapi3` 로 계약을 만들고 docs 미러(`contracts/specs/openapi3-server.yml`)에 옮길 diff 를 확인한다(마감 단계에서 반영).
5. **전체 검증** — `./gradlew spotlessCheck build`.

## 건드리지 않는 것

항목 수정 경로(PATCH), 확정(`ApproveMeetingReviewHandler`), `signals`·`outline`·관계, 항목 응답의 필드.

## 확인할 것

- 클러스터 `ordinal` 하한은 `MeetingSummaryResult` 로 확인(spec 열린 질문 1).
- 단위·IT 는 Testcontainers 를 쓰므로 Docker 가 떠 있어야 한다.
