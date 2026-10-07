# 영속 동작 고정 테스트 — 아웃박스 · 임대 · 채팅 턴 — 구현 기록

- 이슈: APP-975 (PRO-57-I07). 정본은 docs `projects/PRO-57-…/docs/issues/PRO-57-I07-persistence-behavior-tests-others.md`, 시나리오는 같은 폴더 위 `docs/qa.md`. 선행 사례는 APP-971(`docs/issues/APP-971-persistence-behavior-tests/plan.md`)
- 프로덕션 코드는 한 줄도 안 바꿨다. 새 통합 테스트 파일 셋과 이 문서뿐이다. 엔티티 분리·규칙 이동은 하지 않았다
- 새 시험 파일은 도메인마다 하나씩이다(테스트 패키지가 원본 패키지를 따르고, 모듈로 나눌 때 도메인째 옮긴다)
  - `outbox/infra/persistence/OutboxPersistenceBehaviorIT` (이하 `OB`)
  - `diarization/infra/persistence/DiarizationJobPersistenceBehaviorIT` (이하 `DZ`)
  - `agentchat/infra/persistence/AgentChatPersistenceBehaviorIT` (이하 `CH`)
- 충돌 가능 파일: 없다(새 파일 넷). 형제 이슈가 같은 테스트 폴더에 파일을 더해도 겹치지 않는다
- 새 Spring 컨텍스트를 만들지 않는다(`AbstractIntegrationTest` 한 벌, 생성자 주입). 기존 시험은 고치지 않았다

## 동작 × 테스트 표

`기존` 은 이 이슈 전에 있던 시험(앞 몇 단어로 줄임), `신규` 는 위 세 파일의 시험이다.

해석 하나: 이슈의 「트랜잭션 필수 저장」을 아웃박스 쪽에서는 **트랜잭션 필수 집기**(`Propagation.MANDATORY`)와 **저장한 알림이 커밋에 묶임**으로 읽었다. `save` 자체는 트랜잭션을 요구하지 않고(`OutboxCommitKickIT` 가 밖에서 저장하면 알림이 버려지고 poller 가 보낸다고 고정), 잠금을 쥐려면 트랜잭션이 필수인 쪽은 두 집기 메서드뿐이다.

### 아웃박스

| # | 동작 | 위치 | 기존 | 신규 |
|---|---|---|---|---|
| O1 | 목록 집기가 남이 쥔 행을 건너뛴다(`SKIP LOCKED`) | `OutboxEventJpaRepository.claimPendingIds` | `OutboxEventRepositoryIT` 동시에 집으면 같은 행을 두 번 안 준다(건너뛰지 않으면 둘째가 막혀 시한 초과), `OutboxCommitKickIT` kick 이 보내는 동안 poller 는 같은 행을 집지 못한다 | 없음(충분) |
| O2 | id 집기가 남이 쥔 행을 건너뛰고 `null` 이다 | `claimPendingId` | 없었다(kick 쪽 길이 poller 의 잠금을 만났을 때) | `OB` 남이 쥔 행은 id 로 집어도 기다리지 않고 건너뛴다 |
| O3 | 목록 집기는 트랜잭션 밖에서 터진다 | `OutboxEventRepositoryImpl.claimPending` `MANDATORY` | `OutboxEventRepositoryIT` 트랜잭션 밖에서 집으면 터진다 | 없음(충분) |
| O4 | id 집기도 트랜잭션 밖에서 터진다 | `claimPendingById` `MANDATORY` | 없었다 | `OB` 트랜잭션 밖에서 id 로 집으면 터진다 |
| O5 | id 집기는 `PENDING` 이고 차례가 된 행만 준다(나간 행·미룬 행·없는 행은 `null`) | `claimPendingId` 의 `status`·`next_attempt_at` 조건 | 목록 쪽 조건은 `보낸 것은 다시 안 집힌다`·`실패하면…밀린다`. id 쪽은 `OutboxCommitKickIT` 미룬 행이 나가지 않는다로 한쪽만 | `OB` 나간 행과 미룬 행과 없는 행은 id 로도 안 집힌다 |
| O6 | 저장한 알림은 커밋 뒤에만 가고 롤백이면 안 간다 | `OutboxEventRepositoryImpl.save` | `OutboxCommitKickIT` 롤백하면 발행하지 않는다, 트랜잭션 밖에서 저장하면 시도하지 않는다 | 없음(충분) |

### 화자 분리 잡 임대

| # | 동작 | 위치 | 기존 | 신규 |
|---|---|---|---|---|
| D1 | 두 인스턴스가 같은 잡을 안 집는다 | `DiarizationJobJpaRepository.claimNextId` | `DiarizationJobStateHandlerIT` 두 스레드가 같은 잡을 안 집는다 (**잡이 하나뿐이면 `SKIP LOCKED` 없이도 통과한다** — 깨어난 쪽이 조건을 다시 평가해 빈손이 된다) | `DZ` 다른 트랜잭션이 쥔 잡은 건너뛰고 다음 잡을 바로 집는다(잡 둘, 쥔 채로 둘째가 집음) |
| D2 | 먼저 만든 준비된 잡부터 | `claimNextId` `ORDER BY created_at` | 없었다 | `DZ` 먼저 만든 준비된 잡을 먼저 집는다 (`created_at` 을 뒤집어 놓아 삽입 순서와 갈림) |
| D3 | 만료된 `ASSEMBLING` 은 다시 집힌다 · 제출한 잡·살아 있는 lease 는 안 집힌다 · 놓은 lease 는 바로 집힌다 | `claimNextId` where 절 | `DiarizationJobStateHandlerIT` 제출한 잡은 lease 가 만료돼도…, 조립 중에 죽은 잡은…, lease 가 살아 있는 동안은…, 놓은 lease 는… | 없음(충분) |
| D4 | lease 주인이 아니면 합본·제출·마감·반납이 안 먹는다 | `recordMerged`·`recordSubmitted`·`finish`·`releaseLease` | 같은 파일 남이 다시 집은 잡의 lease 는 안 놓는다, lease 를 잃은 작업자의 기록은…, lease 를 잃은 작업자의 늦은 실패는… | 없음(충분) |
| D5 | 합본 기록은 `ASSEMBLING` 일 때만 먹는다 (owner 가 같아도) | `recordMerged` 의 `stage` 조건 | 없었다(위는 owner 불일치만) | `DZ` 조립 중이 아닌 잡에는 owner 가 같아도 합본을 못 적는다 |
| D6 | 제출 기록은 `provider_job_id` 가 비었을 때만 먹는다 (owner·단계가 맞아도) | `recordSubmitted` 의 `provider_job_id is null` 조건 | 없었다 | `DZ` 이미 업체 잡 ID 가 있는 잡에는 owner 가 같아도 제출을 못 적는다 |
| D7 | 늦은 실패가 성공을 못 덮는다(잡 행 비관적 락) | `findByIdForUpdate`·`findByProviderJobIdForUpdate` | `DiarizationJobStateHandlerIT` 처리 성공 저장과 경합한 늦은 실패가… | 없음(충분) |
| D8 | 제출 뒤 복구는 워치독의 조회 몫이다 | `findStaleSubmitted` | `RecoverStaleDiarizationJobsServiceIT` 제출한 지 얼마 안 됐으면 안 물어본다, 보존 한도… | 없음(충분) |

### 채팅 턴 · 도구 승인

| # | 동작 | 위치 | 기존 | 신규 |
|---|---|---|---|---|
| C1 | 확정 전이는 안 끝난 턴에서만, 먼저 굳힌 쪽만 true. 대기→대기는 막는다 | `settleIfLive` | `AgentChatTurnRepositoryIT` 먼저 굳힌 쪽만 true 를 받는다, 취소와 워치독이 동시에…, 승인 대기 중인 턴도…, 승인 대기 턴을 다시 승인 대기로… | 없음(충분) |
| C2 | 재개는 `WAITING_APPROVAL` 일 때만 되고 끝난 턴을 되살리지 않는다 | `resumeFromApproval` 의 `status` 조건 | `ToolApprovalResolutionHandlerIT` 턴이 승인 대기가 아니면 404 이고 claim 도 롤백된다(핸들러 경유로 한 상태) | `CH` 승인 대기가 아닌 턴은 재개되지 않고 끝난 턴을 되살리지 않는다 (실행 중·완료·대기 셋을 한 번에) |
| C3 | 되돌리기는 `IN_PROGRESS` 일 때만 되고 끝난 턴을 되살리지 않는다 | `backToApproval` 의 `status` 조건 | `ToolApprovalResolutionHandlerIT` 되돌리면 승인과 턴이 함께 제자리로 간다(성공 경로만) | `CH` 승인 대기로 되돌리기는 실행 중인 턴에서만 되고 끝난 턴을 되살리지 않는다 |
| C4 | 타임아웃 굳히기는 본 `updated_at`·토큰이 **각각** 같고 실행 중일 때만 먹는다 | `settleTimeoutIfCurrent` | `FailStaleAgentChatTurnsServiceIT` 오래된 watchdog snapshot 은…(상태·시각·토큰이 한꺼번에 바뀐 경우) | `CH` 타임아웃 굳히기는 본 시각과 토큰이 각각 같을 때만 먹는다 |
| C5 | 토큰이 비어 있으면 `null` 끼리 같다 (SQL `= null` 은 참이 아니라 별도 분기) | `settleTimeoutIfCurrent` 의 `is null and :token is null` | 없었다 | `CH` 토큰이 없는 턴은 토큰 없이 본 것과만 같다고 본다 |
| C6 | 하트비트 토큰은 실행 중이고 본 시각이 같을 때만 적는다 | `recordHeartbeatToken` | 같은 `FailStale…IT` snapshot 시험이 대기 상태와 옛 시각을 본다 | 없음(충분) |
| C7 | 승인 claim 은 `PENDING` 에서만, 되돌리기는 `RESOLVING` 에서만. 확정(APPROVED)된 승인을 되살리지 않는다 | `claimForResolution`·`releaseClaim` | `ToolApprovalResolutionHandlerIT` 더블 클릭에도 하나만 통과한다, 없는 승인과 이미 눌린 승인이 같은 404 다, 되돌리면…(성공 경로) | `CH` 도구 승인 claim 과 되돌리기는 상태가 맞을 때만 먹고 확정된 승인을 되살리지 않는다 |
| C8 | 승인 등록은 없을 때만, 사라진 대화는 0행 | `insertIfAbsent` | `ToolApprovalsIT` 같은 approvalId 재수신은 무시한다, …동시에 도착해도…, 사라진 채팅의 승인 요청은… | 없음(충분) |

모든 칸에 기존 또는 신규 시험 이름이 있다.

## 신규 시험이 지키는 조건 — 일부러 지워 본 결과

각 변경을 `src/main` 에 하나씩 가해(적용 후 되돌림) 세 파일을 돌렸고, 아래 시험이 실패했다. 15건 모두 의도한 시험이 빨개졌고 **그 시험만** 빨개졌다(한 변경이 다른 신규 시험을 깨뜨린 경우는 C4 가 둘로 지운 것뿐이다). 매번 `git status` 가 새 파일만 남아 깨끗했다. 스크립트는 작업 중 임시로 썼고 남기지 않았다.

| 지운 조건 | 실패한 시험 |
|---|---|
| `claimPendingId` 의 `SKIP LOCKED` | `OB` 남이 쥔 행은 id 로 집어도 기다리지 않고 건너뛴다 |
| `claimPendingById` 의 `MANDATORY` → 기본 | `OB` 트랜잭션 밖에서 id 로 집으면 터진다 |
| `claimPendingId` 의 `AND status = 'PENDING'` | `OB` 나간 행과 미룬 행과 없는 행은 id 로도 안 집힌다 |
| `claimPendingId` 의 `AND next_attempt_at <= :now` | `OB` 나간 행과 미룬 행과 없는 행은 id 로도 안 집힌다 |
| `claimNextId` 의 `SKIP LOCKED` | `DZ` 다른 트랜잭션이 쥔 잡은 건너뛰고 다음 잡을 바로 집는다 |
| `claimNextId` 의 `ORDER BY created_at` | `DZ` 먼저 만든 준비된 잡을 먼저 집는다 |
| `recordMerged` 의 `stage = ASSEMBLING` | `DZ` 조립 중이 아닌 잡에는 owner 가 같아도 합본을 못 적는다 |
| `recordSubmitted` 의 `provider_job_id is null` | `DZ` 이미 업체 잡 ID 가 있는 잡에는… |
| `resumeFromApproval` 의 `status = WAITING_APPROVAL` | `CH` 승인 대기가 아닌 턴은 재개되지 않고… |
| `backToApproval` 의 `status = IN_PROGRESS` | `CH` 승인 대기로 되돌리기는 실행 중인 턴에서만… |
| `settleTimeoutIfCurrent` 의 `updated_at = :observedAt` | `CH` 타임아웃 굳히기는 본 시각과 토큰이 각각… |
| `settleTimeoutIfCurrent` 의 토큰 조건 전체 | `CH` 타임아웃 굳히기는 본 시각과 토큰이…, `CH` 토큰이 없는 턴은… |
| `settleTimeoutIfCurrent` 의 토큰 `null` 분기만 | `CH` 토큰이 없는 턴은 토큰 없이 본 것과만 같다고 본다 |
| `claimForResolution` 의 `status = PENDING` | `CH` 도구 승인 claim 과 되돌리기는… |
| `releaseClaim` 의 `status = RESOLVING` | `CH` 도구 승인 claim 과 되돌리기는… |

## 판단과 시험 설계

- **O2·D1 은 한 트랜잭션이 행을 쥔 채 다른 스레드의 트랜잭션이 집게 하고 5초 안에 끝나는지 본다.** 잠금 건너뛰기가 없으면 둘째가 쥔 쪽의 커밋을 기다려 시한을 넘고 실패한다. 쥔 쪽이 커밋하지 않고 기다리는 구조라 거짓 통과가 없다(일찍 끝나도 건너뛴 것)
- **D1 의 기존 시험은 `SKIP LOCKED` 를 못 지킨다.** 잡이 하나뿐이면 `SKIP LOCKED` 없이도 깨어난 쪽이 where 를 다시 평가해 빈손이 되어 같은 결과다. 둘째 잡을 만들어 「건너뛰고 다음 것을 집는다」로 고정했다
- **D2·D5·D6 의 전제 상태는 JDBC 로 만든다.** 도메인이 `created_at` 을 되돌리거나 제출된 잡에 lease owner 를 남기는 길을 안 열기 때문이다. D5·D6 은 owner·단계 불일치로 이미 막히는 기존 시험에서 한 조건만 남기려고 나머지가 맞는 행을 직접 세운다
- **네이티브 `@Modifying` 호출은 `TransactionTemplate` 안에서 부른다**(D5·D6). 운영 핸들러가 `@Transactional` 이라 레포지토리 단독 호출에는 트랜잭션이 없다(APP-971 과 같은 판단)
- `CH` 는 `AgentChatTurnRepositoryImpl`·`ToolApprovalRepositoryImpl` 을 부른다(조건부 UPDATE 가 사는 자리의 바로 위). `liveTurn` 은 `StartAgentChatTurnHandler` 를 지나므로 「시작된 턴」의 정의가 한 벌이다
- 노트·세션 쪽과 달리 여기는 낙관적 락·변경 감지 의존이 없어 매핑 시험을 더하지 않았다. 채팅의 `touch`(`flushAutomatically`)는 이 이슈 범위(턴·도구 승인 상태 조건) 밖이라 표에 넣지 않았다

## 설계와 달라진 것

없다. 이슈의 두 항목을 모두 채웠다. 파일은 APP-971 처럼 한 파일에 모으지 않고 도메인별 셋으로 나눴다 — 셋이 서로 다른 도메인이고 모듈 분할 때 같이 움직이므로 도메인 패키지에 둔다.

## 증거

- 새 시험 12건(`OB` 3 · `DZ` 4 · `CH` 5) 통과
- `./gradlew spotlessCheck build` · 기준선 대조 결과는 아래 「build · 기준선」

## 남은 위험

- O2·D1 은 5초 시한이 느린 CI 에서 거짓 실패를 낼 수 있다(둘째 트랜잭션이 5초 안에 못 끝날 때). 건너뛰기가 정상이면 밀리초 단위로 끝난다
- C6·D3 처럼 「충분」으로 둔 칸은 기존 시험이 한 조건을 한꺼번에 본다. 기존 시험이 바뀌면 이 표를 다시 맞대야 한다

## build · 기준선

- `./gradlew spotlessCheck build` — 통과(5분 20초, 실패 0). 새 시험 12건 포함
- 테스트 목록 대조(`test-results.sh compare`): 기준에서 **빠지거나 FAILED 가 된 줄 0건**, 늘어난 줄만 있다. 이 이슈의 12건 말고도 기준 커밋(`c0c98a8a`) 뒤에 프로젝트 브랜치로 병합된 선행 이슈(APP-971 `TranscriptionPersistenceBehaviorIT`, 경계 규칙·리스너 기준선 테스트 등)의 시험이 늘어난 줄로 보인다
- 계약 해시(`contract.sh build` → `compare`): `차이 없음`(openapi3.yml `2f7b0792…`, asyncapi.yml `56b8892c…`)
- 리스너 목록·인벤토리 `compare` 는 `차이 있음`이다. 이 이슈는 `src/main` 을 안 건드렸으므로(`git status` 가 새 테스트 파일뿐) 그 차이는 프로젝트 브랜치에 먼저 병합된 선행 이슈가 만든 것이다 — 이 이슈의 몫이 아니다
