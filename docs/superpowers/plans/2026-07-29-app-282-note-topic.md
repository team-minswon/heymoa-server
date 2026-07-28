# APP-282 노트 실시간 토픽 구현 계획

## 목표

`/topic/notes/{noteId}`를 멤버 전용 실시간 채널로 열고, 회의·전사·공유챗 이벤트를
트랜잭션 커밋 뒤 팬아웃한다. 승인 이벤트는 제외한다.

## 구현 역할

1. 구독 보안: SUBSCRIBE default-deny, 조용한 거절, 주기적 멤버십 재검증, 구독자 상한.
2. 전사·회의: application event 발행 지점을 lifecycle 초크포인트에 연결.
3. 공유챗: token·message_end·lock application event를 정상·중단 경로에 연결.
4. 통합(root): `/topic` broker, AFTER_COMMIT listener, topic DTO, AsyncAPI와 DocsTest,
   아웃바운드 풀·단일 인스턴스 천장 문서화.

## 검증

- focused 단위·통합·WebSocket DocsTest
- `./gradlew spotlessCheck build`
- `./gradlew clean openapi3`
- AsyncAPI CLI validate
- Claude Opus 5, effort medium, plan mode 공격적 P1/P2 검증 2개
- P1/P2 수정 뒤 전체 게이트와 Opus 2개 재실행

## 통합 순서

feature 브랜치 push → CI 통과 → server `dev` squash merge. 제품 `main`은 건드리지 않는다.
