# 공용 계층 이동 0 — realtime 이 쓰는 커널을 core 모듈로 — 구현 기록

- 이슈: APP-973 (PRO-57-I60)
- 정본: docs `projects/PRO-57-하나의-boot-안에서-ws와-api-경계-분리/docs/issues/PRO-57-I60-core-cut-kernel.md`, 구조·검증은 같은 폴더 위 `docs/architecture.md`·`docs/qa.md`·`docs/risks.md`
- 이 프로젝트의 첫 **실제 코드 이동**이다. 기준 커밋은 프로젝트 브랜치 `f0343397`(APP-980)

## 착수 조건 — 커널 목록을 다시 구했다

`RealtimeOwnershipRuleTest` 가 계산해 `build/boundary/realtime-kernel.txt` 로 낸 목록이 **87개**다(APP-993 기록은 79개, +8 = +10%). 중단 조건(제안·프로젝트 엔티티가 든 경우, 약 +30% 이상)에 걸리지 않아 진행했다.

- 목록 안 영속 클래스는 일곱뿐이다: `AuditableEntity`(`@MappedSuperclass`), `Note`, `AudioObject`, `TranscriptGap`, `TranscriptSegment`, `TranscriptionSession`, `WorkspaceMember`. **제안·프로젝트 엔티티는 없다.**
- 제안·프로젝트 이름이 든 파일(`ProjectView`·`ProjectReader`·`Proposal*` 열거형·`ProposalChangedEvent`·`Proposal*Projection`)은 전부 `shared` 의 열거형·값 객체·포트·이벤트 payload 이고 APP-984 가 옮겨 둔 것이다
- 이동 뒤(프로젝트 브랜치로 rebase 한 상태)에 다시 계산해도 87개이고 전부 `core/` 아래에 있다. 허용 목록 `realtime-violations.txt` 는 이미 비어 있어 지울 줄이 없다

## 바뀐 것

| 변경 | 내용 |
|---|---|
| 이동 87개 | `git mv src/main/kotlin/com/heymoa/… core/src/main/kotlin/com/heymoa/…` — **패키지·내용 불변**, 순수 rename 87건(`git diff -M --numstat` 에서 내용이 바뀐 줄 0) |
| `core/build.gradle.kts` | `micrometer-core`·`jackson-annotations` 를 `implementation` 으로. `TranscriptionMetrics`(`MeterRegistry`)·`TranscriptToken`(`@JsonAnyGetter`)이 쓴다. 둘 다 조립 모듈이 이미 같은 버전으로 끌어오던 전이 의존이라 새 의존성이 아니다(`dependencies --configuration runtimeClasspath` 에서 `micrometer-core:1.17.1`·`jackson-annotations:2.21` 확인) |
| `build.gradle.kts` (루트) | `kover(project(":core"))` 외 네 모듈. **빠지면 커버리지 리포트에서 이동한 클래스가 조용히 사라진다** — 실측: 선언 없이 `koverXmlReport` 는 `Note` 0건·1616 클래스, 선언 뒤 1750 클래스(+134 = 이동한 파일의 클래스. 파일 이름과 바깥 클래스가 맞는 것이 118, 나머지는 `*Kt` 파일 클래스) |
| `src/test/kotlin/com/heymoa/support/CoreEntityOpenTest.kt` | 새 시험 둘 — core 에 영속 클래스가 있다 / 전부 final 이 아니다 |
| `harness/rules/architecture.md` · `AGENTS.md` | 모듈 절(소스가 있는 모듈은 core 뿐, core 라이브러리 직접 선언, 영속 클래스 비 final 시험, 모듈 이동과 로거 규칙의 관계)·경로 표 |
| `docs/issues/APP-944-…/listeners.sh` | 기본 `SRC` 를 루트와 `<모듈>/src/main/kotlin` 전부로. 안 고치면 파일이 core 로 간 만큼 리스너 목록이 조용히 줄어든다 |
| 이 폴더 `rehearse.sh` | 이미지 교차 기동 한 번(아래) |

조립 모듈이 core 를 의존하는 선은 APP-1000 이 이미 만들어 두었다(`implementation(project(":core"))`). core 는 임시로 `api(data-jpa)`·`api(hypersistence-utils)` 와 `heymoa.persistence-conventions` 를 이미 가지고 있어 손대지 않았다.

## 판단

- **컴파일 결과로 확정**: 목록(소스 텍스트 폐포)과 컴파일 결과가 어긋난 파일은 **0개**였다. `:core:compileKotlin` 이 조립 모듈 클래스 없이 통과했다(미해결은 위 두 라이브러리뿐). 목록에 더한 파일 없음
- **`internal`**: 옮긴 파일에 `internal` 선언이 없다(`TranscriptionWaits` 는 APP-993 이 이미 공개로 열었다). 새로 연 선언이 없어 APP-1000 plan 의 「영구」·「되돌릴」 목록은 **변경 없음**
- **로거를 선언한 클래스**(`AudioIngestHandler`·`TranscriptionSessionLifecycleHandler`)는 옮겼다. 규칙(`architecture.md`, `logging.md`)이 막는 것은 `scope_name` 이 바뀌는 패키지 이동이고, 이번 이동은 패키지·클래스 이름이 같아 로거 이름이 그대로다. 대시보드가 읽는 로그(`전사 공백 기록`·`전사 부착: `)는 realtime 소속 `TranscriptGapRecorder`·`TranscriptionAttachment` 에 있어 이번에 안 옮겼다. 규칙 문서에 그 구분을 적었다
- **`@QueryProjection` 투영 DTO**(`TranscriptSegmentProjection`)가 core 에 남아 있다. APP-1000 의 최종 방침(투영은 persistence)과 어긋나지만 이 이슈는 영속 이동(I27)을 안 한다 — `QTranscriptSegmentProjection` 은 core 의 KSP 가 만들고 조립 모듈의 Dao 가 쓴다(빌드·영속 통합 테스트 통과). I46/I56 에서 옮긴다
- **`NoteTopicEvent`** 가 `note/application/event` 와 `shared/application/event` 두 곳에 있는 것(APP-993 이 기록한 APP-984 중간 상태)은 둘 다 커널이라 둘 다 갔다
- KSP: 병합 컴파일 첫 시도에서 루트 `kspKotlin` 이 한 번 `FAILED` 로 끝난 적이 있다(원인 출력은 못 잡았고 같은 명령 재실행에서 통과). 이후 `clean` 빌드를 여러 번(전체 build 둘, `clean openapi3` 둘, 이미지 빌드 둘) 돌려 재발하지 않았다. 재현되지 않아 원인은 모른다

## 완료 기준별 증거

| # | 기준 | 증거 |
|---|---|---|
| 1 | `:core:build` 단독 통과 + 전체 `build` | `./gradlew :core:clean :core:build` → `BUILD SUCCESSFUL`(`core:koverVerify` 포함). 전체 `clean spotlessCheck build` → `BUILD SUCCESSFUL in 3m 40s`, 테스트 3028건 실패 0 |
| 2 | 영속 통합 테스트·기동·I06 동작 테스트 동일 | 아래 「테스트 목록 대조」. `TranscriptionPersistenceBehaviorIT` 등 영속 동작 테스트와 `@Query` JPQL 검증이 걸린 컨텍스트 기동 포함 전부 통과 |
| 3 | 영속 클래스가 final 이 아님 | `CoreEntityOpenTest` 통과. 음성 확인: 임시로 `final class` `@Entity` 를 core 에 두면 「final 이 아니다」시험이 실패(되돌림) |
| 4 | 새 JPA 엔티티를 공용 계층에 두면 규칙 실패 | 임시 `@Entity`(`TmpNegativeEntity`)를 `core/src/main/kotlin/com/heymoa/note/domain/` 에 두자 `BoundaryRuleTest > 엔티티 선언 > 허용 목록 밖에 새 엔티티 파일이 없다` 실패(APP-945 가 모듈 소스를 읽는다). 지웠다 |
| 5 | 리스너 처리 시점 기준선 | `EventListenerTimingBaselineTest` 통과(전체 build 안). 소스 목록은 아래 |
| 6 | 허용 목록에서 커널 항목이 빠져 있음 | `realtime-violations.txt` 는 이미 항목 0줄. `core-infra-imports.txt` 의 `AuditableEntity` 줄은 core 의 엔티티가 `common.infra` 를 import 하는 것이라 남는다(I46/APP-950 이 걷는다) |
| 7 | 컨텍스트 인벤토리 | 아래 |
| 8 | kover 에 옮긴 클래스가 있음 | 이동한 87 파일의 클래스 118개가 `report.xml` 에 있고 117개가 한 줄 이상 실행됨(`Note` LINE 39/39). 루트 `kover(project(":core"))` 로 보완 |
| 9 | 단일 jar 기동·TranscriptionAcceptanceTest | 아래 「이미지 교차 기동」(health UP·401/101/CONNECTED). `TranscriptionAcceptanceTest` 는 전체 build 의 일부로 통과했고 기준선에서 사라진 케이스가 없다 |
| 10 | 이전·이후 이미지 교차 기동 | 아래 |
| 11 | rename 만 | 아래 「diff」 |
| 12 | 기준선 대조 | 아래 |

### 기준선 대조

기준 파일(`APP-944/baseline/*`)은 그 뒤 병합된 형제 이슈(APP-977·980·986 등)의 합법적 변화가 섞여 있어 그대로 맞대면 다르다. 그래서 **이동 직전 커밋을 같은 방법으로 돌린 값**과 맞댔다(이 이슈의 몫만 가른다).

| 대조 | 결과 |
|---|---|
| 계약 해시(`contract.sh build` 이동 전 워크트리 ↔ 이동 후, `compare`) | `계약 산출물: 차이 없음`, 종료 0. 값은 `openapi3.yml 2f7b0792…a7f276`, `asyncapi.yml 56b8892c…b0a53` — 기준선과도 같다 |
| 테스트 목록(`test-results.sh compare`) | 사라진 테스트·상태 변화 0. `<` 19건은 형제 이슈가 패키지를 옮긴 `AgentChatMetricsTest`·`AgentChatTurnMetricsTest`·`TranscriptionMetricsTest`(`infra` → `application`)로, 클래스 단순 이름을 맞추면 전부 `>` 쪽에 같은 이름·같은 PASSED 로 있다(이 이슈는 테스트를 옮기지 않았다). `>` 는 새 테스트(형제 이슈의 것과 이 이슈의 `CoreEntityOpenTest` 2건) |
| 리스너 처리 시점(`listeners.sh`, 이동 전 트리 ↔ 이동 후 트리) | 66줄 동일(`diff` 0). `listeners.sh` 가 `SRC` 를 모듈까지 읽게 고친 뒤의 값이고, 고치지 않으면 파일이 core 로 간 만큼 목록이 줄어든다 |
| 인벤토리(`ContextInventoryIT`, 이동 전 워크트리 ↔ 이동 후) | **바이트 동일**(`diff` 0). `event-listeners` 실행 순서·`scheduled`·`pools`·`beans` 전부 |

### 이미지 교차 기동

`docker build -f deploy/app/Dockerfile .` 이전(`f0343397`)·이후 둘 다 통과. 실행 jar 의 `BOOT-INF/lib/core.jar` 는 이전 261 바이트(빈 모듈) → **이후 323040 바이트**(처음으로 소스가 실림). `app.jar` 114411970 → 114401251 바이트.

절차는 APP-996 `plan.md` 「롤백 리허설」과 같다(`rehearse.sh`: PostgreSQL 18.4·Valkey 9.1 컨테이너, `AWS_SQS_LISTENER_ENABLED=false`, `OTEL_SDK_DISABLED=true`, APP-996 의 `ws-check.py`). 같은 DB 를 그대로 쓰며 번갈아 띄웠다.

| 순서 | 이미지 | health | ws-check | 기동(1회 값) | ERROR·Exception 로그 줄 |
|---|---|---|---|---|---|
| 1 | before | UP | 401 / 101 / CONNECTED | ~11s | 0 |
| 2 | after | UP | 401 / 101 / CONNECTED | ~10s | 0 |
| 3 | before | UP | 401 / 101 / CONNECTED | ~10s | 0 |
| 4 | after | UP | 401 / 101 / CONNECTED | ~11s | 0 |

못 한 것은 APP-996 과 같다 — lab·ECS 기동, 실제 `healthCheck` 판정, SQS·S3·SES 경로, 오디오 프레임을 실은 WebSocket 흐름, 로그 키(Q9) 점검. 컨테이너·네트워크·이미지는 지웠다.

### diff

`git diff -M --numstat origin/pro-57/…..HEAD` 에서 내용이 바뀐 파일은 `AGENTS.md`(+1)·`harness/rules/architecture.md`(+4/−2)·`build.gradle.kts`(+6)·`core/build.gradle.kts`(+3)·`listeners.sh`(+3/−2)와 새 파일(`CoreEntityOpenTest.kt`·이 폴더)뿐이다. 나머지 87건은 rename 이고 줄 변경 0이다.

## 안 한 것

- 영속 구현·`@QueryProjection` 투영 DTO·Flyway 이동(I27), realtime 소속 파일 이동(I30·I31), 목록 밖 파일(I24~I26), 패키지 이름 변경
- core 의 `api(data-jpa)`·`persistence-conventions` 임시 구성 철거(I46)
- 테스트 이동 — 테스트는 조립 모듈에 그대로 있고(I34) 단언은 하나도 안 바꿨다

## 설계와 달라진 것

- 이슈에 없던 **루트 `kover(project(":core"))` 선언**을 더했다. 이슈 완료 기준(kover 에 옮긴 클래스가 있다)이 「빠지면 build 스크립트 보완」을 허용한다
- 이슈에 없던 **`listeners.sh` 기본 소스 범위** 수정. 이동으로 기준선 스크립트가 틀린 답을 낸다
- core 에 `micrometer-core`·`jackson-annotations` 선언이 필요했다(새 의존성이 아니라 이미 쓰던 것을 core 에도 선언)

## 남은 위험·충돌 가능 파일

- 충돌 가능: 이동한 87개 파일을 **내용 수정**하는 형제 브랜치(rename 감지로 대개 자동 병합되지만 작은 파일은 감지가 실패할 수 있다), `harness/rules/architecture.md` 모듈 절, `AGENTS.md` 경로 표, 루트 `build.gradle.kts` 의 `dependencies`, `core/build.gradle.kts`
- 형제 이슈가 커널 파일(노트·전사·워크스페이스 멤버십·`shared`)을 고치려면 새 경로(`core/src/main/kotlin/…`)에서 해야 한다
- core 가 `data-jpa` 를 `api` 로 노출하는 임시 구성이라 `api`·`realtime` 모듈이 컴파일에서 JPA 를 볼 수 있다 — 막는 것은 규칙 테스트이고 I46 이 걷는다
- 스케줄러·리스너 등록 순서는 인벤토리가 이동 전과 같음을 확인했지만, 이후 이슈가 모듈을 더 가르면 `@Order` 없는 같은 이벤트 리스너의 빈 등록 순서가 달라질 수 있다(architecture.md 「같은 이벤트·같은 종류의 리스너…」)
