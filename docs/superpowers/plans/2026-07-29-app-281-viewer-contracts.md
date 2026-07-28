# APP-281 뷰어 계약 보강 구현 계획

> Branch: `feature/app-281-viewer-contracts`

## 목표

뷰어가 회의·녹음 상태와 전사 세션 경계를 REST와 WebSocket 공개 계약만으로 판정하게 한다.

## 구현 역할

1. 노트 목록·상세 projection과 응답에 `meetingStatus`, nullable `meetingStartedAt`을 추가하고
   DocsTest로 OpenAPI 계약을 고정한다.
2. 기존 `findOpenByNoteId`를 재사용해 노트별 현재 전사 세션 조회를 만들고 접근 권한과
   없음 응답을 기존 패턴으로 검증한다.
3. `final` 이벤트에 `transcriptionSessionId`를 추가하고 실제 DTO 직렬화 테스트와
   `asyncapi.yml`을 함께 갱신한다.
4. `clean openapi3`, AsyncAPI CLI, 전체 build 후 docs·web 계약 미러와 생성 클라이언트를 맞춘다.

## 검증과 병합

- `./gradlew spotlessCheck build`
- `npx --yes @asyncapi/cli validate asyncapi.yml`
- `./gradlew clean openapi3`
- 미러 갱신 뒤 web `pnpm orval`과 관련 테스트
- Claude Opus 5 두 공격 리뷰가 같은 라운드에서 `NO_FINDINGS`
- server PR `[APP-281] 뷰어가 필요한 회의·전사 계약 보강`을 `dev`에 병합
