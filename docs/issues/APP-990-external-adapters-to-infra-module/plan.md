# 외부 어댑터의 모듈 이전 (I28) — 구현 기록

- 이슈: APP-990 (PRO-57-I28). 정본: docs `projects/PRO-57-…/docs/issues/PRO-57-I28-external-adapters-module.md`, 구조는 같은 폴더 위 `docs/architecture.md`
- 이동은 `git mv` 이고 패키지·내용은 그대로다(로거를 선언한 클래스는 패키지를 바꾸지 않는다). 파일 내용이 바뀐 것은 `S3AudioObjectStore` 의 생성자 가시성 한 단어뿐이다

## 판정 방법

각 `infra`(영속 구현 `infra/persistence` 제외) 파일을 import 그래프로 봤다. (1) 직접 import 하는 파일의 소속(realtime = `realtime-owned.txt`, 나머지 = api), (2) 그 어댑터가 구현하는 포트·값 타입이 realtime 소속 파일의 import 폐포(APP-993 의 판정 도구와 같은 방식)에 드는가. 결과:

- api·realtime 이 **직접 import 하는 어댑터는 없다**(포트 뒤에 있다). 직접 import 는 api 소속 presentation 이 api 소속 infra 를 쓰는 것뿐이다
- 포트가 realtime 폐포에 드는 어댑터는 `S3AudioObjectStore`(`AudioObjectStore` — realtime 의 `DurableAudioWriter`·`AudioStoreWarmup` 과 REST·화자 분리가 함께 쓴다) 하나다. 나머지 어댑터의 포트는 api 쪽에서만 쓰인다

## 이동 목록

| 간 곳 | 파일 | 근거 |
|---|---|---|
| `infra` (1) | `transcription/infra/s3/S3AudioObjectStore` | 둘 이상의 모듈이 쓴다. 생성자 `internal` → 공개(아래) |
| `core` (5) | `common/infra/http/{OutboundCallMetrics,OutboundHttpLoggingConfig,OutboundHttpLoggingInterceptor,OutboundOutcome}`, `common/infra/scheduling/MdcTaskDecorator` | api 소속 presentation(`OAuth2LoginHttpClientConfig`)이 import 하고 모든 도메인 어댑터가 쓴다. `common-ownership.txt` 의 소속을 `api` → `shared` 로 고쳤다(`MdcTaskDecorator` 는 원래 `shared`) |
| `api` (51) | `agentchat/infra/{AgentChatExecutorConfig,ai/*,redis/*}`, `agentdelegation/infra/oauth/*`(6), `analysis/infra/{AnalysisDispatchExecutorConfig,MeetingAnalysisLifecycleLog,MeetingReviewLifecycleLog,ai/*}`, `auth/infra/{DesktopLoginAdmission,jwt/*}`, `diarization/infra/{DiarizationAssemblyConfig,ffmpeg/*,pyannote/*,s3/*}`, `integration/infra/{OAuthStateCodec,OAuthTokenClient,TokenEncryptor}`, `outbox/infra/{OutboxKickExecutorConfig,OutboxSchedulerConfig,sqs/*}`, `project/infra/{ProjectAnalysisLifecycleLog,SummaryRedispatchSchedulerConfig,ai/*}`, `proposal/infra/TranscriptAnalysisPublishProperties`, `workspace/infra/email/*` | api 만 쓰는 어댑터(`api` 로 간다), 그리고 APP-980 분류표에서 api 소속으로 표시한 `infra` 파일 전부 |

**남은 것(조립 모듈 `src/main/kotlin` 의 `infra`)** — 이동 대상이 아니다. 영속 구현은 APP-989(`persistence`), realtime 전용(리스 설정·ECS·Soniox)은 APP-1001(`realtime`)이 먼저 병합돼 rebase 뒤 이미 그쪽에 있다.

| 파일 | 이유 |
|---|---|
| `common/infra/clock/ClockConfig`, `common/infra/scheduling/SchedulingConfig` | `common-ownership.txt` 에서 assembly(api·realtime 이 함께 쓰는 빈 설정). 아무도 import 하지 않는다 |
| `src/main/resources/templates/email` | 초대 메일 템플릿. 클래스패스 리소스라 모듈이 달라도 읽힌다 — 리소스 이동은 이 이슈의 범위가 아니다 |

### 판단 — 이슈 문장과 다르게 읽은 곳 ③

- 이슈·`architecture.md` 도식은 「S3 · SQS · SES · ai」를 `infra` 의 예로 든다. import 그래프로 보면 SQS·SES·ai 는 api 만 쓴다. 그래서 이슈의 규칙 그대로 **한 모듈만 쓰는 어댑터는 그 모듈(api)로** 보냈고 `infra` 에는 S3 오디오 저장소만 남았다. realtime 이 나중에 SQS 같은 것을 쓰게 되면 그때 `infra` 로 올린다
- 이슈는 외부 어댑터와 api 소속 `infra` 파일만 말한다. 수명주기 로그·실행기·스케줄러 설정(`*LifecycleLog`·`*ExecutorConfig`·`SummaryRedispatchSchedulerConfig`·`DiarizationAssemblyConfig`)은 어느 쪽도 아니지만 api 만 쓰고 조립 모듈에 남기면 후속 이슈(I32 …)에서 api 가 조립 모듈을 import 하게 되므로 같이 `api` 로 보냈다

## 빌드 설정

- `api/build.gradle.kts`: `core` + 옮겨 온 코드가 쓰는 라이브러리(restclient·validation·thymeleaf·data-redis·security·oauth2-authorization-server·jackson·resilience4j·AWS s3·sesv2·spring-cloud-aws-sqs). 전부 루트가 이미 같은 버전으로 선언하는 것이다. 하나씩 빼 보며 컴파일이 되는 최소만 남겼다
- `infra/build.gradle.kts`: `core` + AWS s3 (BOM 포함)
- `core/build.gradle.kts`: `spring-boot-restclient` 추가 — 옮겨 온 `OutboundHttpLoggingConfig` 의 `RestClientCustomizer` 가 이 아티팩트(Boot 4 분할)에 있다
- **`api` 의 의존에 `persistence`·`infra` 가 없다**(아래 증거). 루트(조립)만 둘을 의존한다

## `internal` 방침 (APP-1000 방침)

`S3AudioObjectStore` 의 `internal constructor` 를 **공개로 열었다**. 쓰는 곳은 이동 전 테스트 `S3AudioObjectStoreIT` 뿐이라 APP-1000 의 「이동 전 테스트만 쓰는 것 — 되돌릴 목록」(I35·I37 이 테스트를 `infra` 로 옮길 때 `internal` 로 되돌린다)에 해당한다. 그 문서의 표(`docs/issues/APP-1000-…/plan.md`)에 「APP-990 이 열었다」를 적었다. 이 PR 의 `internal` 은 이것 하나다

## 규칙 테스트·목록

| 파일 | 변경 |
|---|---|
| `ModuleBoundaryRuleTest` | (1) presentation→infra 규칙이 **`core` 모듈에 있는 타입의 import 는 세지 않는다**(공용 구성은 공용 계층이라 infra 직접 의존이 아니다) — 자기 시험 `it` 1개 추가. (2) `같은-모듈-내(api)` 표시한 대상이 **실제로 `api` 모듈 파일**인지 보는 `it` 1개 추가(소속 표시가 파일 위치와 어긋나면 실패). 기존 단언은 바꾸지 않았다 |
| `presentation-infra-imports.txt` | 변경 없음. 13줄 모두 표시가 유효하다 — api 11줄의 대상은 이제 전부 `api` 모듈에 있고(새 `it` 가 확인), realtime 2줄은 APP-1001 이 대상과 파일을 함께 `realtime` 모듈로 옮겨 같은 모듈 안이다 |
| `common-ownership.txt` | `common/infra/http/*` 4줄의 소속 `api` → `shared`(core 로 이동) |
| `harness/rules/architecture.md`·`AGENTS.md` | 모듈 절과 경로 표에 `api`·`infra` 소스를 적었다. core 가 직접 선언하는 라이브러리 목록에 `spring-boot-restclient` 추가 |

## APP-980 분류표와 `rg` 대조 (api 소속 `infra` 파일)

APP-980 plan 의 분류표에서 「api」로 표시된 `infra` 파일 8개(표 행으로는 7행)가 조립 모듈에 남지 않았다. 각 파일을 루트와 `api/` 에서 찾았다.

| 파일 | 루트 `src/main/kotlin` | `api/src/main/kotlin` |
|---|---|---|
| `agentchat/infra/AgentChatExecutorConfig` | 없음 | 있음 |
| `agentdelegation/infra/oauth/AgentOAuthEndpoints` | 없음 | 있음 |
| `agentdelegation/infra/oauth/AgentOAuthTokenGenerator` | 없음 | 있음 |
| `agentdelegation/infra/oauth/DigestOAuth2AuthorizationStore` | 없음 | 있음 |
| `auth/infra/DesktopLoginAdmission` | 없음 | 있음 |
| `diarization/infra/pyannote/PyannoteWebhookVerifier` | 없음 | 있음 |
| `outbox/infra/OutboxSchedulerConfig` | 없음 | 있음 |
| `proposal/infra/TranscriptAnalysisPublishProperties` | 없음 | 있음 |

`find src/main/kotlin -path '*infra*' -name '*.kt' | grep -v /persistence/` 는 realtime 전용(Soniox·ECS·리스 설정)과 `ClockConfig`·`SchedulingConfig` 만 낸다(rebase 뒤 값은 아래 「증거」).

## 증거

기준은 프로젝트 브랜치 팁 `d842eca3`(APP-989·APP-1001 병합 뒤)에서 같은 명령으로 만든 목록이다. 모든 값은 이 이슈를 그 위로 rebase 한 상태에서 잰 것이다.

| 기준 | 결과 |
|---|---|
| `./gradlew clean spotlessCheck build` (`build/kspCaches */build/kspCaches` 삭제 뒤) | `BUILD SUCCESSFUL in 3m 32s`, 3024건 실패 0. 팁 단독은 3022건 |
| `:api`·`:realtime`·`:infra` `runtimeClasspath` 의 `project :` 의존 | 셋 다 `project :core` 하나. `infra`·`persistence` 는 `api`·`realtime` 에 없다 |
| `./gradlew :core:build` | 통과(infra·api 없이). `core` 에 `spring-boot-restclient` 하나 추가 |
| 계약 해시(`contract.sh build` 양쪽 → `compare`) | `계약 산출물: 차이 없음`. openapi3 `2f7b0792…a7f276`, asyncapi `56b8892c…b0a53` |
| 테스트 목록 | 팁 대비 **감소·개명 0건**, 늘어난 것은 `ModuleBoundaryRuleTest` 의 `it` 2건뿐 |
| 리스너(`listeners.sh gen` 양쪽 diff) | 같다(66줄) |
| 인벤토리(`ContextInventoryIT` 양쪽 diff) | 같다. 빈 이름·스케줄·스캔 순서 모두 달라진 줄이 없다 |
| 이동 diff | `git diff -M origin/pro-57/… HEAD`: 57건이 rename, 내용이 바뀐 것은 `S3AudioObjectStore`(생성자 가시성) 하나. 나머지 변경은 빌드 설정 3개·규칙 문서 2개·규칙 테스트 1개·목록 1개·plan 1개 |
| kover | `koverXmlReport` 에 `S3AudioObjectStore`(infra)·`SesInvitationEmailSender`·`DesktopLoginAdmission`(api)·`OutboundHttpLoggingInterceptor`(core) 가 있다. 루트 `kover(project(":infra"))`·`kover(project(":api"))` 선언은 APP-1000 에서 이미 있어 보완이 필요 없었다 |
| 실행 jar | `BOOT-INF/lib/` 에 `api.jar`(195KB)·`infra.jar`(9KB)가 실린다 |
| `docker build -f deploy/app/Dockerfile .` | 통과 |
| 단일 jar 기동 | 임시 PostgreSQL 18·Redis 컨테이너, `local` 프로필, SQS 리스너 자동 시작만 끔, 가짜 AWS 키로 기동 — `/actuator/health` `UP`(컨테이너는 지웠다). SQS 리스너까지 켠 첫 시도는 가짜 키라 큐 해석에서 실패했다 — 빈 조립은 그 앞까지 통과했다 |

## 남은 위험·충돌 가능 파일

- 형제 이슈 APP-989·APP-1001 은 이미 병합됐고 rebase 에서 `AGENTS.md`·`architecture.md`(모듈 절 한 문단)·`ModuleBoundaryRuleTest`(문서 주석·자기 시험) 가 충돌해 둘 다 살려 풀었다. 이후 I32·I33 이 같은 문단을 또 고친다
- `infra` 모듈은 파일 하나(S3)다. 이슈·도식의 「SQS·SES·ai 는 infra」와 다르게 api 로 보낸 판단이 이슈 정본의 `architecture.md` 도식(`INFRA` 노드의 문구)과 어긋난다 — docs repo 는 이 PR 밖이라 고치지 않았다
- `api` 가 `application.yml` 의 설정 키·`@ConfigurationProperties` 를 스캔 경로로 받는다는 점은 변하지 않았다(패키지 불변). 단 api 에 `kotlin-spring`(규약 플러그인)이 없으면 기동에서 실패하므로 `heymoa.kotlin-conventions` 를 지우지 말 것
- 초대 메일 템플릿(`templates/email`)은 루트 리소스에 남았다. `api` 를 따로 띄우는 단계(I33 이후)에서 같이 옮겨야 한다
