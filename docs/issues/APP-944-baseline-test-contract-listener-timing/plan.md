# 시작 시점 기준선 — 테스트 결과 · 계약 산출물 · 이벤트 처리 시점 — 구현 기록

- 이슈: APP-944 (PRO-57-I01)
- 정본: docs `projects/PRO-57-하나의-boot-안에서-ws와-api-경계-분리/docs/issues/PRO-57-I01-baseline-test-contract-listener-timing.md`, 기준선 표는 같은 폴더 위 `docs/qa.md`
- 기준 커밋 X: `c0c98a8a` (`dev`, [APP-942] #360). 프로젝트 브랜치 `pro-57/하나의-boot-안에서-ws와-api-경계-분리` 는 이 커밋에서 갈라졌다
- 모듈 분할은 하지 않았고, 기준선과 다른 기존 테스트는 고치지도 지우지도 않았다. 코드 변경은 새 통합 테스트 `ContextInventoryIT` 하나다

이 폴더의 스크립트는 저장소 루트를 자기 위치(`docs/issues/APP-944-…/`)에서 세 단계 위로 잡는다. 모듈로 나눈 뒤에도 이 폴더가 저장소 루트의 `docs/issues/` 아래에 있으면 그대로 돈다. 환경 변수 `ROOT`(저장소 루트), `SRC`(`listeners.sh` 가 읽는 소스 폴더)로 바꿀 수 있고, 모듈로 나뉘면 `SRC` 를 모듈들의 상위 폴더(`src/main/kotlin` 대신 저장소 전체 등)로 주면 된다.

## 산출물

| 파일 | 무엇 | 다시 만드는 명령 | 맞대는 명령 |
|---|---|---|---|
| `baseline/test-results.txt` | `클래스⇥테스트 이름⇥PASSED/FAILED/SKIPPED` 정렬 목록 | `./gradlew spotlessCheck build` 후 `./test-results.sh gen <출력>` | `./test-results.sh compare` |
| `baseline/flaky.txt` | 기존 불안정 테스트(비교에서 뺀다) | 손으로 관리 | `test-results.sh` 가 읽는다 |
| `baseline/contract.sha256` | `build/api-spec/openapi3.yml` 과 루트 `asyncapi.yml` 의 sha256 | `./contract.sh build <저장소> <출력.sha256>` | `./contract.sh compare <A> <B>` |
| `baseline/listeners.txt` | 이벤트 리스너·발행·`afterCommit` 처리 시점 목록(소스에서) | `./listeners.sh gen baseline/listeners.txt` | `./listeners.sh compare` |
| `baseline/inventory.txt` | 기동한 컨텍스트 인벤토리 | `./inventory.sh gen` | `./inventory.sh compare` |

스크립트는 전부 같은 폴더에 있는 bash 이고 종료 코드는 같다. **같으면 0, 다르면 다른 줄·파일 이름을 출력하고 1, 입력이 없거나 비면 2.** 아래 명령은 이 폴더(`docs/issues/APP-944-baseline-test-contract-listener-timing/`)에서 돈다. `JAVA_HOME` 은 JDK 25 로 맞춘다.

### 1. 전체 테스트 결과

```bash
./gradlew spotlessCheck build                   # 저장소 루트에서. CI_TESTS 는 켜지 않는다
./test-results.sh compare                       # build/test-results/test/*.xml 을 기준과 맞댄다
./test-results.sh gen /tmp/now.txt              # 목록만 다시 만들 때
```

기준은 **2924건 전부 통과, 실패 0** 이다(`./gradlew spotlessCheck build` 2분 48초, `c0c98a8a` + 이 이슈의 새 테스트 1건). 이 이슈의 코드를 더하기 전의 순수 `c0c98a8a` 에서도 먼저 돌렸다 — 2923건 전부 통과(3분 23초). 두 목록의 차이는 새 `ContextInventoryIT` 한 줄뿐이다. `compare` 가 `2914건` 으로 보이는 것은 불안정 클래스 10건(`flaky.txt`)을 양쪽에서 뺐기 때문이다. 정확한 건수의 정본은 `baseline/test-results.txt` 의 줄 수다.

**기존 불안정 테스트.** `TranscriptionDrainSchedulerTest` 는 전체 실행에서만 간헐 실패하고 단독 실행에서는 통과한다. 이 이슈에서 전체를 세 번(첫 실행, 새 테스트 포함 두 번) 돌렸을 때는 실패하지 않았다. 단독은 `./gradlew cleanTest test --tests '…TranscriptionDrainSchedulerTest'` 를 3회 돌려 3회 모두 10건 통과(10s·5s·6s). `baseline/flaky.txt` 에 클래스 단위(`*`)로 적어 두었고 `compare` 는 그 클래스를 양쪽에서 빼고 비교한다. **기록에 없던 새 간헐 실패는 목록에 더하지 않는다** — 이슈에서 원인을 찾는다.

### 2. 계약 산출물 (A/B)

같은 `dev` 커밋 X 에서 이동 전과 이동 후를 각각 빌드해 해시를 맞댄다.

```bash
# 이동 전: X 의 워크트리 (dev 에서 파거나 git worktree add --detach <경로> <X>)
./contract.sh build <X 워크트리> /tmp/before.sha256
# 이동 후: X 를 병합한 프로젝트 브랜치의 워크트리
./contract.sh build <프로젝트 브랜치 워크트리> /tmp/after.sha256
./contract.sh compare /tmp/before.sha256 /tmp/after.sha256   # 같으면 "계약 산출물: 차이 없음", 0
```

`build` 는 그 저장소에서 `./gradlew clean openapi3` 를 돌린 뒤 두 파일의 sha256 을 `해시  이름` 두 줄로 쓴다(`clean` 을 빼면 삭제된 경로가 되살아난다 — rule `api-contract`). 이미 만든 산출물을 읽기만 하려면 `hash`. 이 이슈의 기준(`baseline/contract.sha256`)은 아래 값이고 `compare baseline/contract.sha256 <새 해시>` 로 맞댈 수도 있다.

```
2f7b079243aec177036047ca528ce9ec35faa9dcc8015fb7096c095983a7f276  openapi3.yml
56b8892c748854268a05a2ef2cf28bfcde472581cd42ee324edd48e7591b0a53  asyncapi.yml
```

**프로젝트 브랜치가 `dev` 를 따라갈 때의 절차.** 프로젝트 브랜치에 `dev` 를 병합(또는 rebase)하면 X 가 바뀐다.

1. 새 X 를 정한다 — 프로젝트 브랜치에 병합한 `dev` 의 커밋 해시.
2. 이동 전: 그 X 에서 워크트리를 파 `contract.sh build` 를 돌린다. 이동 후: 프로젝트 브랜치의 같은 시점에서 `contract.sh build` 를 돌린다.
3. 둘을 `compare` 한다. 같으면 끝이고 아래 기록에 새 X 와 해시를 한 줄 더한다. 다르면 이동 이슈가 계약을 바꾼 것이다 — 이슈에서 고친다.
4. 계약이 **합법적으로** 바뀐 병행 브랜치가 `dev` 로 들어와 X 의 해시가 달라졌으면 `baseline/contract.sha256` 을 새 X 의 이동 전 해시로 갱신하고, 무엇이 왜 달랐는지(PR 번호)를 아래 기록에 적는다. 기록 없이 기준을 갱신하지 않는다.

**갱신 기록** (이 표가 기준 커밋의 이력이다. 줄은 지우지 않고 더한다)

| 날짜 | 기준 커밋 X | openapi3.yml | asyncapi.yml | 사유 |
|---|---|---|---|---|
| 2026-10-07 | `c0c98a8a` | `2f7b0792…a7f276` | `56b8892c…b0a53` | 최초 기준(APP-944) |

### 3. 이벤트 리스너 처리 시점

```bash
./listeners.sh compare            # 지금 소스에서 만든 목록을 baseline/listeners.txt 와 맞댄다
./listeners.sh gen baseline/listeners.txt   # 기준을 다시 만들 때(기록 없이 하지 않는다)
```

`src/main/kotlin` 을 읽어 `[listener]`(`@EventListener`·`@TransactionalEventListener` 의 이벤트 타입·phase·`fallbackExecution`·`@Async`·`@Order`), `[publish]`(`publishEvent` 호출 위치), `[afterCommit]`(`afterCommit { }` 사용처), `[sync]`(`registerSynchronization` 직접 사용), `[async-enable]` 를 한 줄씩 낸다. 키는 `클래스#함수` 이고 경로·줄 번호는 넣지 않는다 — 파일을 모듈로 옮겨도 같은 줄이 나온다. 분류는 다음과 같다.

| 선언 | 처리 시점 |
|---|---|
| `@EventListener` | 발행 스레드에서 동기. 발행 쪽 트랜잭션 안이다 |
| `@TransactionalEventListener` (phase 기본 `AFTER_COMMIT`) | 커밋 뒤. 발행 때 트랜잭션이 없으면 안 돈다 |
| `@TransactionalEventListener(fallbackExecution = true)` | 커밋 뒤, 트랜잭션이 없으면 발행 스레드에서 즉시(`NoteTopicEventListener`) |
| `@Async` 가 더해진 것 | 전용 풀로 비동기(`OutboxCommitKick`, 풀 `OUTBOX_KICK_EXECUTOR`) |
| `afterCommit { }` / `registerSynchronization` | 직접 커밋 콜백. 트랜잭션이 없으면 즉시 실행(`common/infra/persistence/AfterCommit.kt`) |

**한계.** 소스를 정규식으로 읽는다. 변수로 넘긴 이벤트(`UtteranceWriter#publishTopicEvent` 는 `event=event`)와 메서드 참조(`PublishTranscriptAnalysisRunService`)는 이벤트 타입을 못 풀어 그대로 적는다. `ApplicationListener` 구현 클래스는 이 코드베이스에 없어 읽지 않는다. 실행 순서는 소스가 아니라 인벤토리 `event-listeners` 가 낸다(아래). I05 가 이 목록을 테스트로 승격한다.

### 4. 컨텍스트 인벤토리

```bash
./inventory.sh compare     # 통합 테스트를 돌려 새로 만든 인벤토리를 baseline/inventory.txt 와 맞댄다. Docker 가 떠 있어야 한다
./inventory.sh gen         # 기준을 다시 만들 때
```

`ContextInventoryIT`(`src/test/kotlin/com/heymoa/config/`)가 기존 `AbstractIntegrationTest` 컨텍스트 한 벌을 그대로 써서(새 컨텍스트 없음) `build/baseline/inventory.txt` 를 쓴다. 전체 `./gradlew build` 안에서도 같은 파일이 나오고 기준과 바이트 단위로 같다. 섹션은 다음과 같다. 클래스는 단순 이름이라 패키지가 바뀌어도 줄이 같다.

| 섹션 | 내용 |
|---|---|
| `rest` | `RequestMappingHandlerMapping` 의 메서드·경로 → 컨트롤러#메서드 |
| `stomp` | `@MessageMapping`·`@SubscribeMapping` 과 `SimpleUrlHandlerMapping` 의 엔드포인트(`/ws/transcriptions`) |
| `scheduled` | **빈 클래스**의 `@Scheduled` 를 반사로 읽은 것: 트리거(원문 `[해석값]`)와 `scheduler=` 풀 이름. 검사 프로파일에는 처리기가 없어 처리기 목록이 비어서 이렇게 만든다 |
| `pools` | `TaskScheduler`·`Executor` 빈 이름, 클래스, 스레드 이름 접두 |
| `sqs-listeners` | 등록된 빈의 `@SqsListener`(검사 프로파일은 `aws.sqs.listener.enabled` 가 꺼져 0건) |
| `sqs-declared` | 스캔 후보 전체의 `@SqsListener` 선언과 등록 여부. 꺼진 큐 리스너도 줄이 남는다 |
| `event-listeners` | 이벤트별 `#n` 이 **실제 실행 순서**(`@Order` 값, 같으면 등록 순서 — Spring 이 쓰는 그대로)와 처리 시점 |
| `conditional` | `@Profile`·`@Conditional*` 이 걸린 설정 클래스와 `@Bean` 메서드의 조건과 `registered=true/false`. 기본 스캐너는 자기 환경으로 조건을 따져 꺼진 설정을 빼므로 조건 평가를 끈 스캐너를 쓴다 |
| `beans` | 빈 이름과 클래스 |

**비결정 이름을 뗀다.** 람다 클래스 이름의 주소(`$$Lambda/0x…`)와 JDK 프록시 번호(`$Proxy332`)는 기동·테스트 순서마다 달라 `$$Lambda`·`$Proxy` 로 접는다. 처음 만든 기준이 이 때문에 다시 만든 파일과 달랐고 그렇게 잡았다.

`inventory.sh` 는 `scheduled` 섹션이 0건이면 비교 전에 2 로 끝나고, 테스트도 `rest`·`stomp`·`scheduled`·`event-listeners`·`sqs-declared`·`beans` 가 비면 실패한다 — 입력이 빠졌는데 빈 파일끼리 같다고 하지 않는다.

## 완료 기준 증거 (2026-10-07, 워크트리 `c0c98a8a` + 이 이슈)

| 기준 | 시험 | 결과 |
|---|---|---|
| 1. 세 기준선과 재생성 명령이 있고 다시 만들면 같다 | 계약: `contract.sh build` 를 이 워크트리에서 두 번 | 두 번 모두 위 두 해시. 값은 이슈가 적은 측정값과 같다 |
|  | 테스트: 같은 XML 에서 `gen` 을 다시 | `cmp` 로 기준과 동일. 전체 `build` 를 두 번 돌려 `compare` 가 `차이 없음 (2914건)` 으로 0 |
|  | 리스너: `listeners.sh gen` 다시 → `compare` | 63줄, 차이 없음, 0 |
|  | 인벤토리: `inventory.sh gen` 다시 → `compare`, 전체 `build` 의 산출물 `cmp` | 차이 없음, 바이트 동일 |
| 2. 같은 커밋 이동 전·후가 같으면 0 | 이 워크트리와, 같은 `c0c98a8a` 의 별도 `git worktree add --detach` 경로에서 각각 `contract.sh build` 후 `compare` | `계약 산출물: 차이 없음`, 종료 코드 0. 경로가 달라도 해시가 같다 |
| 3. `asyncapi.yml` 한 글자를 바꾸면 다른 파일 이름을 내고 비 0 | 1행 앞에 공백 한 글자를 넣고 `contract.sh hash` → `compare baseline/contract.sha256` | `다름: asyncapi.yml  (A=56b8892c… B=4a8ac1e2…)`, 종료 코드 1. `openapi3.yml` 은 같다고 치고 안 나온다. `git checkout asyncapi.yml` 로 되돌린 뒤 다시 `compare` 하면 0 |
| 4. 인벤토리: 스케줄 목록이 비어 있지 않고 빈 하나를 스캔 밖으로 빼면 빠진 이름을 낸다 | `scheduled` 13건, `rest` 113건. 임시로 `DesktopAuthCleanupScheduler` 의 `@Component` 를 주석 처리하고 `inventory.sh compare` | `-desktopAuthCleanupScheduler DesktopAuthCleanupScheduler#cleanup …`(scheduled), `-desktopAuthCleanupScheduler DesktopAuthCleanupScheduler`(beans), 섹션 개수 13→12, 1268→1267, 종료 코드 1. `git checkout` 으로 되돌린 뒤 `git status` 가 깨끗하고 다시 `compare` 하면 0 |

테스트 결과 비교도 같은 방식으로 시험했다. 기준 목록의 한 건을 `FAILED` 로 바꿔 `compare` 하면 그 케이스 줄을 `<`·`>` 로 내고 1 로 끝난다.

## 마지막 게이트

`./gradlew spotlessCheck build` — 통과, 2분 48초, 2924건 중 실패 0. `TranscriptionDrainSchedulerTest` 는 이번에도 전체 실행에서 실패하지 않았다(단독 3회 통과는 위).

## 알아 둘 것

- 기준 커밋 X 에 묶인 값이다. 병행 브랜치가 계약·이벤트·스케줄을 합법적으로 바꿔 `dev` 로 들어오면 위 갱신 절차대로 기준과 기록을 같이 갱신한다.
- 인벤토리의 `beans` 에는 테스트 전용 빈(`com.heymoa.support` 아래 대체 구현)이 섞여 있다. 이동 전·후 같은 테스트 지원 코드를 쓰므로 비교에는 문제가 없지만 운영 컨텍스트와 같지는 않다. 운영 프로파일의 컨텍스트는 이 방법으로 못 본다(검사 프로파일에는 `@EnableScheduling` 이 없고 큐 리스너가 꺼져 있다 — 그래서 `scheduled`·`sqs-declared`·`conditional` 은 반사·스캔으로 읽는다).
- `event-listeners` 의 `order=2147483647` 은 `@Order` 가 없다는 뜻이다. 같은 이벤트의 순서는 등록 순서가 정하고 그 순서는 빈 정의 순서(스캔 순서)에 달려 있어, 모듈로 나누면 바뀔 수 있다. 예: `ContextClosedEvent` 는 `AgentChatStreamPump` → `TranscriptionDrainScheduler` 순이다(Q17 의 입력).
- 인벤토리 비교는 통합 테스트라 Docker(Testcontainers)와 약 20초가 든다.
