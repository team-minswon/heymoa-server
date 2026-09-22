# 도구 승인 흐름 — 진행 판정과 정산 트랜잭션

- 이슈: [APP-667](https://linear.app/minswon/issue/APP-667)
- spec: docs `origin/docs/app-667/tool-approval-flow:projects/_미분류/APP-667/spec.md` @ `38c1faf`
- 프로젝트 브랜치: 없음
- APP 브랜치: `fix/app-667/tool-approval-flow` ← `dev`
- 병합: APP → `dev` 를 PR 로, squash
- 검증: `./gradlew spotlessCheck build`

**이 구현은 실험 브랜치 `실험/동시성-감사` 의 `ad9f85a6` 을 새 `dev` 위로 cherry-pick 한 것이다.** 겹친 파일은 없었다.

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | **어긋나지 않는다.** SSE 프레임 이름과 응답 DTO 를 안 건드린다. heymoa-ai 와의 계약도 그대로다 — ai 가 202 뒤 백그라운드로 첫 프레임을 쓰는 성질을 서버가 견디는 방향이다 |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | **ai 의 기동 순서는 코드로 확인했다** — `agent_chats.py` 가 202 를 먼저 주고 태스크가 첫 프레임을 쓴다. 「1초 tick 이 그 창을 거의 항상 잡는다」는 창의 길이(토큰 조회 + HTTP + 태스크 기동)와 tick 주기의 비교이고 **재지는 않았다.** 노트 외래키가 V36 에서 사라진 것은 마이그레이션에서 확인했다 |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 모두 확인했나 | **정산 호출자 셋을 확인했다** — SSE 펌프, 워치독, 중지·전송 HTTP. 워치독 조회를 넓히면서 인덱스를 봤고 **마이그레이션은 안 넣었다**: 새 WHERE 가 살아 있는 턴 부분 유니크 인덱스의 술어와 정확히 같아 그 인덱스를 탄다. 검사 더블은 `@SpykBean` 을 피해 `ProxyFactory` 로 운영과 같은 트랜잭션 인터셉터를 씌웠다(컨텍스트 캐시 유지) |
| 되돌리기 | 복구 비용은 얼마인가 | **커밋 revert 하나.** 스키마·데이터 무변경 |
| 사람에게 물은 것 | spec 의 열린 질문에 답이 났나 | 열린 질문 없음 |

## 건드리는 것

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| `agentchat/application/FailStaleAgentChatTurnsService.kt` | 꼬리 시각만 보고, 실행 중인 턴만 읽는다 | 꼬리와 `updated_at` 중 늦은 쪽. 안 끝난 턴 전부를 읽되 승인 대기는 꼬리가 종료 프레임일 때만 굳힌다. 시간 초과 정산 뒤 취소 키 |
| `agentchat/application/AgentChatTurnRepository.kt` · `infra/persistence/*` | `findAllInProgress` | `findAllLive`. 승인 대기로 가는 전이는 실행 중에서만 |
| `agentchat/infra/persistence/ToolApprovalRepositoryImpl.kt` | 승인 INSERT 가 `REQUIRES_NEW` | 정산과 한 트랜잭션. 주석의 낡은 근거를 고친다 |
| `agentchat/application/ToolApprovalEventHandler.kt` | 별도 트랜잭션 전제의 예외 처리 | 그 처리 제거 |
| `agentchat/application/SettleAgentChatTurnHandler.kt` | `@Transactional` 안에서 스트림을 읽는다 | 프레임을 먼저 읽고 `TransactionTemplate` 으로 연다 |
| `agentchat/application/GetAgentChatMessagesService.kt` | 두 읽기가 각자 스냅샷 | 한 스냅샷으로 묶는다 |
| `agentchat/domain/AgentChatTurnStatus.kt` | 주석이 where 절과 다르다 | 실제 규칙으로 |

## 순서

한 커밋으로 들어와 있다. 리뷰는 아래 순서로 읽으면 된다. **④와 ⑤는 한 쌍이다** — 승인 등록만 고치면 재생 경로가 중복 행을 커밋한다.

### 1. 진행 시각을 늦은 쪽으로 (승인 직후 죽는 것)

- 검증: `./gradlew test --tests '*FailStaleAgentChatTurnsServiceIT'`

### 2. 워치독이 안 끝난 턴 전부를 본다 (승인 대기 좌초)

- 검증: 같은 IT + `AgentChatTurnRepositoryIT`

### 3. 승인 등록을 한 트랜잭션으로 + 전이 규칙 좁히기

- 검증: `./gradlew test --tests '*SettleAgentChatTurnHandlerIT' --tests '*AgentChatTurnRepositoryIT'`

### 4. 스트림을 트랜잭션 밖에서 읽기, 취소 키, 히스토리 스냅샷

- 검증: `./gradlew test --tests 'com.heymoa.agentchat.*'`

## 마지막 관문

`./gradlew spotlessCheck build`. CI 가 PR 에서 같은 검증을 돈다.

## 안 하는 것

- Redis 명령 타임아웃 — [APP-668](https://linear.app/minswon/issue/APP-668)
- 재개 직후 워치독이 매 tick 정산을 시도하고 롤백하는 소음 — 이전부터 있던 동작
- 히스토리 조회의 Redis 읽기 위치 — DB 로 읽은 값에 의존해 순서를 못 바꾼다

---

<!--
규약
- 날짜를 쓰지 않는다.
- 상태·진행률을 쓰지 않는다.
- 설계 근거를 다시 쓰지 않는다. spec 을 가리킨다.
- 이 파일은 작업 레포의 docs/issues/APP-667-tool-approval-flow/plan.md 에 저장한다.
-->
