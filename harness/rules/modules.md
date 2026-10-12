# 모듈 구조와 새 코드의 위치

새 코드를 어느 모듈 어느 폴더에 두는지, 무엇을 import 할 수 있는지는 이 문서가 정합니다. 설계 근거와
단계별 이력은 docs repo `projects/PRO-57-하나의-boot-안에서-ws와-api-경계-분리/docs/architecture.md` 에 있고
여기 옮기지 않습니다. 모듈 의존 방향 표와 조립 모듈 규칙은 rule [`architecture`](architecture.md)에 있습니다.

## 모듈과 책임

| 모듈 | 들어가는 것 | 의존 |
|---|---|---|
| `core` | 도메인 모델(JPA를 모름), 유스케이스·Handler·포트, 이벤트 타입과 동기 리스너, `shared` | 없음 |
| `persistence` | 엔티티와 매핑, Repository·Dao 구현, Querydsl, Flyway 마이그레이션 | `core` |
| `infra` | 둘 이상의 모듈이 쓰는 외부 어댑터(S3 오디오 저장소, PostHog 제품 사건) | `core` |
| `api` | REST·SSE·MCP·OAuth 컨트롤러와 DTO, 보안·예외 핸들러, 큐 소비자, 시계 스케줄러, api만 쓰는 외부 어댑터 | `core` |
| `realtime` | STOMP·노트 토픽, 전사 스트림 런타임, 리스·드레인 스케줄러, Soniox·ECS 클라이언트 | `core` |
| 루트(조립) | `Application`, `application.yml`, 둘 이상의 모듈이 걸치는 설정, 서버 전체 컨텍스트 테스트 | 전부(`api`·`realtime`은 `runtimeOnly`) |

**`api`와 `realtime`은 서로를 모릅니다.** 공유할 것이 생기면 `core`로 내립니다. 하위 모듈끼리도 서로 의존하지 않습니다.

## 새 코드는 어디에 두나

경로는 `<모듈>/src/main/kotlin/com/heymoa/<도메인>/` 아래입니다. 패키지는 모듈과 무관하게 `com.heymoa.<도메인>.<계층>`
그대로입니다 — **모듈 이름을 패키지에 넣지 않습니다.** 같은 패키지가 두 모듈에 걸칠 수 있습니다.

| 새로 만드는 것 | 모듈 | 폴더 |
|---|---|---|
| REST·SSE 엔드포인트, 요청·응답 DTO | `api` | `presentation/api/`(`dto/`). 로직은 `core`의 Service를 부릅니다 |
| MCP·OAuth 엔드포인트 | `api` | `agentdelegation/presentation/mcp/`·`oauth/` |
| WebSocket(STOMP) 메시지·구독 | `realtime` | `presentation/ws/`(`dto/`). 계약은 루트 `asyncapi.yml` |
| 노트 토픽으로 내보내는 메시지 | `realtime` | `note/presentation/ws/`. 이벤트는 값만 싣고 변환은 여기서 합니다 |
| `@Scheduled` 어댑터 | 전사 부착·리스·드레인을 만지면 `realtime`, 그 밖은 `api` | `presentation/scheduler/`. 처리는 `core`의 Service |
| 큐 소비자(`@SqsListener`) | `api` | `presentation/consumer/` |
| 유스케이스(Service)·Handler·Dao 인터페이스·포트 | `core` | `application/` |
| 이벤트 타입과 그 payload | `core` | `shared/application/event/`(여러 도메인이 쓰는 값은 `shared`) |
| 이벤트 리스너 | `core`(반응하는 도메인) | `application/`. 소켓으로 내보내는 반응만 `realtime` |
| 도메인 모델·값 객체·도메인 예외 | `core` | `domain/` · `application/exception/` |
| 엔티티·Repository·Dao 구현 | `persistence` | `infra/persistence/`. `<모델>Entity` |
| 마이그레이션 | `persistence` | `src/main/resources/db/migration/` |
| 외부 호출 어댑터(포트 구현) | 쓰는 모듈 하나면 그 모듈, 둘 이상이면 `infra` | `infra/<외부명>/` |
| `Properties` | application이 읽으면 `core`, 아니면 쓰는 모듈 | `shared/infra/` · `infra/` |
| 둘 이상의 모듈이 걸치는 설정(시계·스케줄링 활성화) | 루트 | `src/main/kotlin/` |
| 테스트 | 아래 | rule [`testing`](testing.md) |

테스트는 대상이 있는 모듈의 `src/test/`에 둡니다(Spring 컨텍스트 없는 단위). 서버 전체 컨텍스트가 필요한
통합·API·인수와 영속 통합은 루트 `src/test/`, 문서화 테스트(`*DocsTest`)는 `api`, WebSocket 계약 시험은 `realtime`입니다.
모듈이 나눠 쓰는 지원 코드는 그 코드가 의존하는 가장 아래 모듈의 `src/testFixtures/`입니다.

## 지킬 것

- **`internal`은 모듈 경계입니다.** 다른 모듈의 main 코드가 쓰는 선언은 공개로 엽니다.
- **의존성은 쓰는 모듈의 `build.gradle.kts`에 직접 선언합니다.** 전이 의존에 기대면 그 모듈이 단독으로 안 빌드됩니다.
  Boot BOM이 관리하는 것은 버전 없이, 아닌 것은 `gradle/libs.versions.toml`에 둡니다. 공통 설정은 `build-logic/`의
  규약 플러그인(`heymoa.kotlin-conventions` 등)을 붙이고 복사하지 않습니다.
- **새 모듈**은 `settings.gradle.kts`의 `include`, 규약 플러그인, 루트 `dependencies {}`와 `kover(...)` 줄을 함께 더합니다.
- 로거를 선언한 클래스의 패키지는 옮기지 않습니다(rule [`logging`](logging.md)).

## 모듈별 빌드

```bash
./gradlew :core:build :persistence:build :infra:build :api:build :realtime:build   # 하위 모듈 단독. 서로 안 보이니 각각 통과해야 합니다
./gradlew spotlessCheck build                                                      # 전체. 커밋 전 게이트
```

모듈 하나만 볼 때는 `./gradlew :<모듈>:build`입니다. 루트 `:test`만 서버 전체 컨텍스트 시험을 돕니다.

## 누가 지키나

| 위반 | 지키는 것 |
|---|---|
| 모듈 사이 의존(`core`→구현, `api`↔`realtime`, 조립 main→`api`·`realtime`) | 컴파일 오류 |
| 같은 모듈 안 계층, 도메인 사이 후방·순환, 새 엔티티 위치 | `ModuleBoundaryRuleTest` · `BoundaryRuleTest` · `CommonOwnershipRuleTest` · `PackageLayoutTest` |
| 위 표의 폴더·모듈 선택, 의존성 선언 위치, 패키지 이름 | 리뷰 — skill [`code-review`](../skills/code-review/SKILL.md)의 「모듈 구조」 렌즈 |
