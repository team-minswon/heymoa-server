# 빈 모듈 선언 — 의존 방향 설정 · Querydsl·KSP 수직 절편 — 구현 기록

- 이슈: APP-1000 (PRO-57-I22)
- 정본: docs `projects/PRO-57-하나의-boot-안에서-ws와-api-경계-분리/docs/issues/PRO-57-I22-empty-modules-and-slice.md`, 구조는 같은 폴더 위 `docs/architecture.md`, 검증은 `docs/qa.md` Q5b·Q7·Q11
- 소스·스키마·마이그레이션 이동은 없다. 모듈 다섯이 **소스 없이** 선언됐고, 아래 절편은 확인용으로 만들었다가 지웠다(경위는 「수직 절편」)

## 바뀐 것

| 파일 | 변경 |
|---|---|
| `settings.gradle.kts` | `include("core", "persistence", "infra", "api", "realtime")` |
| `core/` `persistence/` `infra/` `api/` `realtime/` `build.gradle.kts` | 모듈별 플러그인·의존. 소스 폴더 없음 |
| `build.gradle.kts` (루트) | 다섯 모듈을 `implementation(project(...))` 로 의존 |
| `build-logic/…/heymoa.kotlin-conventions` | `java-library` 추가 — 소비 모듈에 타입을 보이게 하는 `api` 구성이 필요하다 |
| `build-logic/…/heymoa.persistence-conventions` | `querydsl-jpa` 를 `implementation` → `api`. 생성된 Q 타입이 그 라이브러리 타입을 쓴다 |
| `harness/rules/architecture.md` | 「모듈 의존 방향」 절 |
| 이 폴더 `compile-block.sh` | 양방향 컴파일 차단 확인 스크립트(Q5b). I33 이 같은 스크립트로 최종 재확인한다 |

### 의존 방향

| 모듈 | 플러그인 | 의존 |
|---|---|---|
| `core` | `kotlin-conventions` + `persistence-conventions`(임시) | 없음. 임시로 `api(data-jpa)` `api(hypersistence-utils)` |
| `persistence` | `kotlin-conventions` + `persistence-conventions` | `core` |
| `infra` · `api` · `realtime` | `kotlin-conventions` | `core` |
| 루트(조립) | 네 규약 전부 | 다섯 전부 |

`./gradlew :<모듈>:dependencies --configuration compileClasspath` 로 확인했다. 하위 다섯은 `project :core` 하나, 루트는 다섯 전부. 루트의 `runtimeClasspath` 에도 같다. `bootJar` 의 `BOOT-INF/lib/` 에 다섯 jar 가 실린다(소스가 없어 261 바이트).

## 수직 절편 — 결정

가장 위험한 모양으로 확인했다: 감사 기반 클래스(`@MappedSuperclass` + `AuditingEntityListener`)를 상속하는 엔티티, 읽기 전용 열(`insertable = false, updatable = false`)과 네이티브 갱신. 기존 `transcription_sessions` 표를 두 번째 엔티티로 매핑해 새 표·마이그레이션 없이 시험했다(엔티티 이름이 달라 JPQL 충돌 없음). 구성은 아래와 같고 시험 뒤 **전부 지웠다**(새 엔티티는 `BoundaryRuleTest` 가 막고, 운영 컨텍스트에 임시 빈을 남기지 않는다).

```
core         SliceAuditable(@MappedSuperclass) · SliceSession(@Entity) · SliceSessionPort · SliceSessionSummary(일반 타입)
             SliceCoreService(@Service+@Transactional) · SliceCoreConfig(@Configuration)
persistence  SliceSessionProjection(@QueryProjection) · SliceSessionQueryDao(포트 구현, QSliceSession·QSliceSessionProjection 사용)
realtime     SliceRealtimeBean(@Component+@Transactional, core 서비스를 부름)
루트(임시)   SliceRootSession(공용 계층의 @MappedSuperclass 를 상속하는 엔티티) · SliceRootDao(QSliceRootSession 사용)
시험         조립 모듈의 `AbstractIntegrationTest` 기반 IT 하나(새 컨텍스트 없음)
```

**시험 결과.** 3건 모두 통과했다(전체 컨텍스트 기동, PostgreSQL 컨테이너).

| 시험 | 확인한 것 |
|---|---|
| 프록시 | `AopUtils.isCglibProxy` 가 `core` 의 `@Service+@Transactional` 과 `realtime` 의 `@Component+@Transactional` 에서 참. `@Configuration` 은 `SpringCGLIB` 클래스 |
| 저장 | `core` 의 엔티티를 `persist` 하면 TSID(13자)와 `createdAt`·`updatedAt` 이 채워진다(`AuditingEntityListener` 가 `core` 의 `@MappedSuperclass` 에서 동작) |
| 조회·갱신 | `persistence` 의 Querydsl 이 `core` 의 `QSliceSession` 으로 투영을 조회하고, 포트가 `core` 의 일반 타입을 돌려준다. 네이티브 갱신이 읽기 전용 열에 1건 쓰고 두 번째는 0건. `em.getReference` 가 지연 프록시를 돌려준다(엔티티가 final 이 아님) |
| 루트 엔티티 | 조립 모듈의 엔티티가 `core` 의 `@MappedSuperclass` 를 상속하고, 루트 KSP 가 만든 Q 에서 상속한 `createdAt` 을 `select` 에 쓰는 쿼리가 돈다 — I60 의 과도기 구성 |

**음성 시험.** `kotlin-spring` 을 규약 플러그인에서 잠깐 뺐더니 같은 시험이 기동에서 `BeanDefinitionParsingException` 으로 실패했다(`@Configuration` 클래스가 final). 이슈가 말한 「컴파일은 되고 기동에서 실패」를 재현했다. 원복했다.

### 기록할 결정

| 질문 | 결정 |
|---|---|
| Q 클래스를 생성하는 모듈 | **엔티티·`@QueryProjection` 클래스를 선언한 모듈의 KSP 가 만든다**(KSP 는 자기 모듈 소스만 본다). 엔티티가 `core` 에 있는 동안 `QXxx` 는 `core` 에서 나오고, 소비 모듈은 `core` 를 `compileClasspath` 로 보면 쓴다 — 별도 설정 없이 `persistence` 와 루트에서 통과했다 |
| 투영 DTO 를 최종적으로 공용 계층 밖에 두는 방식 | **`@QueryProjection` DTO 는 `persistence` 에 두고, `core` 의 포트는 그것을 모르는 일반 타입(`Result` 계열)을 돌려준다.** 구현이 `Qxxx` 투영으로 읽고 포트 타입으로 옮긴다. 그래서 `core` 에 `@QueryProjection` 이 필요 없다. 기존 투영은 지금 `core`(임시)에 있고 I56 이후 하나씩 이 모양으로 옮긴다 |
| 공용 계층의 포트 시그니처에 나오는 라이브러리 타입 | **소비 모듈이 보게 하려면 `api` 구성**이어야 한다. `core` 가 임시로 `api(data-jpa)` `api(hypersistence-utils)`, 규약 플러그인이 `api(querydsl-jpa)` 를 건다. `api` 구성이 아니면 소비 모듈에서 `jakarta`·`springframework` 가 `Unresolved reference` 였다(`implementation` 으로 바꿔 시험). 이 노출 때문에 `api`·`realtime` 도 JPA 를 컴파일에서 볼 수 있게 된다 — 막는 것은 I23 의 규칙 테스트다 |
| 모듈 사이 `allopen`·프록시·컴포넌트 스캔 기동 | 위 시험 4건 통과. 스캔은 `@SpringBootApplication` 이 `com.heymoa` 라 하위 모듈이 같은 패키지 아래에 있기만 하면 잡는다(모듈 이동은 패키지를 바꾸지 않는다) |
| 모듈별 영속 규약 | `core`(임시)·`persistence`·루트만 `persistence-conventions`. `api`·`realtime`·`infra` 는 엔티티가 없어 안 붙인다(Q7) |

### I46 에서 되돌릴 임시 항목

| 항목 | 위치 | 되돌리는 방법 |
|---|---|---|
| `core` 의 `api(data-jpa)`, `api(hypersistence-utils)` | `core/build.gradle.kts` | 뗀다. `TSID` 를 쓰는 곳은 TSID 라이브러리를 직접 선언한다 |
| `core` 의 `heymoa.persistence-conventions`(KSP·Querydsl·kotlin-jpa·allopen) | `core/build.gradle.kts` | 플러그인 줄을 뗀다. 엔티티가 `persistence` 로 다 가면 안전하다 |
| `persistence-conventions` 의 `api(querydsl-jpa)` | `build-logic/…/heymoa.persistence-conventions` | `core` 에서 규약이 빠지면 `persistence` 와 루트에만 걸리므로 `implementation` 으로 낮춘다 |
| 루트 `dependencies` 의 `implementation(project(":core"))` 등 | 변하지 않는다 | — |

## `internal` 방침

**선언을 단위 테스트가 쓰는 곳은 선언을 공개로 연다. 테스트를 대상 모듈로 함께 옮기는 것은 하지 않는다**(테스트는 I34 전까지 조립 모듈에 있고 서버 전체 컨텍스트·공용 지원 코드를 쓰는 것이 많다). 선언을 여는 시점은 **그 선언의 소유 클래스가 다른 모듈로 이동하는 이슈**다(I22 는 소스를 옮기지 않아 열 것이 없다). 열 때 아래 두 목록 중 어디인지 이슈 댓글·PR 에 적는다.

목록은 `rg '(^|\s)internal\s+(class|interface|object|fun|val|var|const|data|enum|sealed|abstract|open|inline|suspend|lateinit|constructor)\b' src/main` 로 만들었고(`main` 선언 28곳 중 아래), 같은 이름을 `src/test` 와 `src/main` 에서 찾아 대조했다. 목적지는 `architecture.md` 의 소속표(전사 스트림 계층·노트 토픽 = `realtime`, 나머지 = `api`/`core`)를 따랐다. **소속이 확정되는 I29·I31 에서 다시 대조한다.**

### 영구 — 모듈 사이 main 코드가 쓰는 것

| 선언 | 쓰는 곳 | 이슈 |
|---|---|---|
| `TranscriptionWaits.kt` 의 `millisSince`·`drainBudget`·`drainSpreadMs` | realtime 소속 클래스 + 공용 소속 `OpenTranscriptionSessionCleanupHandler`(`millisSince`) | I29(APP-993, `bb032f73`)가 공개로 열었다 — 영구 목록, 테스트 이동 때 되돌리지 않는다 |
| `ContextTimestamp.kt` 의 `formatContextTimestamp` | `proposal` 응답 DTO(api) 와 `NoteTopicEventListener`(realtime) | I17 이 중립 위치로 옮기며 공개로 연다 |

### 이동 전 테스트만 쓰는 것 — 테스트가 대상 모듈로 옮겨질 때 `internal` 로 되돌린다(I35·I37)

| 선언 | 쓰는 테스트 | 열 이슈 |
|---|---|---|
| `ChunkRouter.kt` 의 `Arrival`, `arrivedAtNanos` | `ChunkRouterTest` | I31 |
| `HandoverSender.kt` 의 `CutFacts`, `decideCut`, `cutDeadlines`, `successorHeard`, `EndpointScan`, `scanForCut` | `HandoverSenderTest` | I31 |
| `HandoverReceiver.kt` 의 `HoldVerdict`, `holdVerdict`, `forceRelease` | `HandoverReceiverTest` | I31 |
| `HandoverReceiver` 클래스 | `TranscriptionStreamHandlerHandoverTest` | I31 |
| `UtteranceWriter` 클래스 | `UtteranceWriterTest` | I31 |
| `NoteTopicMetrics.Companion.classify` | `NoteTopicMetricsTest` | I30 |
| `S3AudioObjectStore` 의 `internal constructor` | `S3AudioObjectStoreIT` | I28 — APP-990 이 공개로 열었다. 테스트가 `infra` 로 옮겨질 때 `internal` 로 되돌린다 |

### 열 필요 없음 — 소유 클래스와 쓰는 곳이 같은 모듈에 남는다

`AgentChatStreamPump.disableProxyBuffering`, `AgentChatTurnEventsController.SSE_TIMEOUT_MS`(api, 테스트 없음) · `ProjectKnowledgePaging.toKnowledgePage`(`project/application` 한 패키지) · `ChunkRouter`·`HandoverSender`·`CutDeadlines`·`AttachmentContext`·`TranscriptionAttachment`·`SAME_AXIS`(realtime 안에서만) · `NoteSubscriptionRegistry`·`NoteTopicMetrics.Companion.gauge`(같은 패키지) · `AudioLedger`·`SonioxRealtimeTranscriptionConnection` 의 `internal constructor`(soniox 패키지, 테스트는 직접 부르지 않는다).

`src/test` 의 `internal` 선언(`MeetingReviewDocumentation`·`TranscriptionStreamHandlerTestSupport` 등)은 테스트 소스 집합 안에서만 쓰여 모듈 선언과 무관하다.

## 완료 기준별 증거

| # | 기준 | 증거 |
|---|---|---|
| 1 | api·realtime 상호 import 가 컴파일 오류, 오류가 위반 위치를 가리킴, 되돌린 뒤 통과 | `docs/issues/APP-1000-empty-modules-and-slice/compile-block.sh` → `차단 확인: api → realtime (Importer.kt:3:26 Unresolved reference 'RealtimeOnly'.)`, `차단 확인: realtime → api (… 'ApiOnly')`, `되돌린 뒤 통과`, 종료 0. `compileKotlin` 이 실패하면 `build` 도 실패한다 |
| 2 | 절편 결정·`internal` 방침·되돌릴 목록 | 이 문서 |
| 3 | 임시 `@Transactional`·`@Configuration` 이 단일 jar 기동에서 프록시로 뜸 | 「수직 절편」 프록시 행. 음성 시험으로 시험이 `kotlin-spring` 누락을 잡음을 확인 |
| 4 | 새 모듈이 같은 컴파일러 옵션·테스트 로케일·포맷·커버리지 | 아래 「Q7 대조」 |
| 5 | `docker build -f deploy/app/Dockerfile .` 통과 | 기본 타깃 통과(이미지 해시 `5348fbdd557f…`, 시험 뒤 삭제). 소스가 비어 jar 안에 다섯 모듈 jar 가 실림을 `bootJar` 로 확인 |
| 6 | 기준선 대조 | 아래 「기준선 대조」 |

### Q7 대조

init 스크립트로 `projectsEvaluated` 때 각 프로젝트에서 읽은 값이다.

| 프로젝트 | 컴파일러 옵션 | 테스트 `LANG` | 테스트 힙 | toolchain | spring | jpa·ksp | kover·spotless |
|---|---|---|---|---|---|---|---|
| 루트 | `-Xjsr305=strict` `-Xannotation-default-target=param-property` `-Xemit-jvm-type-annotations` | `en_US.UTF-8` | 2g | 25 | O | O | O |
| `core` `persistence` | 위와 같음 | 같음 | 같음 | 같음 | O | O | O |
| `infra` `api` `realtime` | 위와 같음 | 같음 | 같음 | 같음 | O | 없음 | O |

(`allopen` 은 `kotlin-spring` 이 끌고 오는 것이라 spring 모듈에도 보인다. 엔티티용 `kotlin-jpa`·KSP 는 엔티티를 가진 모듈에만 있다.) `restdocs-api-spec`·`bootJar` 는 루트에만 있다 — 계약 생성 이동은 I36 이다.

### 기준선 대조

| 대조 | 결과 |
|---|---|
| 전체 `./gradlew spotlessCheck build` | `BUILD SUCCESSFUL in 4m 48s`(`clean` 뒤) |
| 계약 해시 (`contract.sh build` → `compare baseline/contract.sha256`) | `계약 산출물: 차이 없음`, 종료 0 (`openapi3.yml 2f7b0792…a7f276`, `asyncapi.yml 56b8892c…b0a53`) |
| 리스너 처리 시점 (`listeners.sh compare`) | `차이 없음` |
| 테스트 목록 (`test-results.sh compare`) | 사라진 테스트·상태 변화 없음. **늘어난 31건은 이 이슈가 아니라 기준선 이후 병합된 이슈의 것**(예: `RepoLayoutTest` 7건, APP-964 등). 이 이슈는 테스트를 더하지 않았다 |
| 인벤토리 (`inventory.sh compare`) | `beans` 1268 → 1269, 더해진 것은 `projectReaderImpl`(APP-994 의 포트 구현). 이 이슈의 빈은 없다 |

## 안 한 것

- 소스·스키마·마이그레이션 이동, 패키지 변경, 규칙 테스트(I23). `BoundaryRuleTest` 의 허용 목록은 건드리지 않았다
- 모듈 하나가 다른 모듈의 엔티티를 쓰는 것을 막는 규칙(컴파일은 막지 않는다 — `core` 가 `api(data-jpa)` 로 보여 주기 때문). I23
- 영속 분리, `@QueryProjection` 을 기존 투영에서 떼는 일(I56 이후)
- 모듈별 `src/test` — 테스트 이동은 I34

## 범위 판단 · 설계와 달라진 것

- **절편을 남기지 않았다.** 이슈는 「작은 쿼리 하나로 확인하고 결정을 기록」이라고만 하고 코드를 남기라고는 안 했다. 새 엔티티는 규칙 테스트(`entity-declarations.txt`)가 막고 운영 컨텍스트에 임시 빈이 남는 것도 피했다. 대신 구성·결과를 이 문서에 적었고, 같은 시험을 I60 이 실제 코드로 다시 한다.
- **`java-library` 를 `kotlin-conventions` 에 더했다.** `api` 구성이 없으면 포트에 나오는 라이브러리 타입을 소비 모듈에 보이게 할 수 없다. 조립 모듈에도 붙지만 `bootJar` 에는 영향이 없다(빌드 성공·jar 이름 불변).
- **`persistence-conventions` 의 `querydsl-jpa` 를 `api` 로 올렸다.** 이슈가 말한 「포트 시그니처의 라이브러리 타입」 문제의 직접 해결이다.
- **`compile-block.sh` 는 영구 파일이다.** I33 의 최종 재확인(Q5b)이 같은 스크립트를 쓴다. 조립 모듈(루트)과 `realtime` 의 M1 확인(Q5a)은 I31 의 몫이다.

## 남은 위험

- **KSP 증분 캐시.** 모듈이 늘거나 소스가 지워진 직후 루트 `:kspKotlin` 이 `Number of loaded files in snapshots differs` 로 실패하는 일이 있었다(이 작업 중 세 번). `rm -rf build/kspCaches` 로 풀리고 `clean` 뒤에는 안 났다. CI·Docker 는 새 체크아웃이라 영향이 없다. 모듈 이동 이슈마다 만날 수 있다.
- **`api`·`realtime` 이 JPA 를 컴파일에서 본다.** `core` 의 임시 `api` 노출 때문이다. 컴파일이 못 막는 곳은 I23 의 규칙 테스트와 I46 이 닫는다.
- **충돌 가능 파일.** 형제 이슈와 겹칠 수 있는 곳: `settings.gradle.kts`(`include` 줄), 루트 `build.gradle.kts`(`dependencies` 맨 앞 모듈 블록), `harness/rules/architecture.md`(「루트 프로젝트가 조립 모듈입니다」 절 뒤), `build-logic` 규약 플러그인 두 개.
- `internal` 목록은 현재 소스 기준이다. I29 의 소속 판정과 형제 이슈의 이동이 끝나면 다시 대조해야 한다.
