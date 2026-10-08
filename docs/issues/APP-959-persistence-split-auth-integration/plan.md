# 영속 분리 10 — 인증 · 도구 연동 (세션 토큰 · 데스크톱 인증 흐름 · 도구 연결) — 구현 기록

- 이슈: APP-959 (PRO-57-I58, 선행 I56 = APP-949). 정본: docs `projects/PRO-57-…/docs/issues/PRO-57-I58-persistence-split-auth-integration.md`
- 알림에서 정한 규약(`harness/rules/architecture.md` 「도메인 모델과 엔티티를 가른 애그리거트」)을 그대로 적용했다. 스키마·마이그레이션·API 변경 없음, 인증 규칙 변경 없음

## 변경 목록 (엔티티 대응표)

| 전 (`core` 공용 계층) | 후 도메인 모델 (`core`, JPA 모름) | 후 엔티티 (`persistence`) | 테이블 |
|---|---|---|---|
| `auth/domain/Account` | `Account` (`create`·`restore`) | `AccountEntity` | `accounts` |
| `auth/domain/Session` | `Session` (`create`·`restore`, `extend`·`revoke`) | `SessionEntity` | `sessions` |
| `auth/domain/DesktopAuthFlow` | `DesktopAuthFlow` (`create`·`restore`, 단계 전이 메서드) | `DesktopAuthFlowEntity` | `desktop_auth_flows` |
| `integration/domain/ToolConnection` | `ToolConnection` (`create`·`restore`, `reconnect`·`updateTokens`) | `ToolConnectionEntity` | `tool_connections` |

- 엔티티는 `AuditableJpaEntity` 를 상속하고 `from(model)`·`toDomain()`·`reflect(model)` 을 가진다(`Account` 는 바뀌는 열이 없어 `reflect` 없음)
- JPA 저장소 4개는 `…Entity` 를 다루고 `@Query` JPQL 의 엔티티 이름을 `SessionEntity`·`DesktopAuthFlowEntity`·`ToolConnectionEntity` 로 고쳤다. 세션 토큰·직전 토큰의 `PESSIMISTIC_WRITE` 변종, 만료 흐름의 `FOR UPDATE SKIP LOCKED` 네이티브 삭제는 영속 모듈에 그대로 있다
- `…RepositoryImpl.save` 는 저장된 모델을 돌려준다(id 없으면 `from`, 있으면 읽어서 `reflect`). `AccountRepositoryImpl.save` 는 id 가 있으면 바꿀 값이 없어 그대로 돌려준다
- `@QueryProjection`: `ToolConnectionStatusProjection`(core)에서 떼어 `persistence` 의 `ToolConnectionStatusRow` 로 옮기고 Dao 구현이 `toProjection()` 으로 옮긴다. `Q` 클래스는 `QToolConnectionEntity`·`QToolConnectionStatusRow`
- `Session` 의 `previousTokenExpiresAt`·`previousTokenHealUntil` 은 코드가 안 쓰는 레거시 열(2차에서 지움)이라 **엔티티에만 매핑을 남기고 도메인 모델에는 없다**. `reflect` 가 건드리지 않아 DB 값은 그대로 보존된다
- 열 선언(`@Column` 길이·nullable·unique, `@Table` 제약)은 원본 그대로 옮겼다 — `ddl-auto: validate` 를 통과한다

### 서비스 · 핸들러 (명시 `save` 추가)

| 위치 | 전 | 후 |
|---|---|---|
| `DesktopAuthHandler.start` | `DesktopAuthFlow(…)` | `DesktopAuthFlow.create(…)` (저장은 원래 명시) |
| `DesktopAuthHandler.launch`·`authenticate`(연결/로그인 두 갈래)·`awaitProvider`·`claimProvider`·`exchange`·`fail` | 잠긴 흐름의 상태를 바꾸고 커밋 때 변경 감지 | 바꾼 뒤 `repository.save(flow)` 명시 |
| `LogoutService` | `revoke` 만 | `revoke` 뒤 `sessionRepository.save` |
| `RefreshTokensService` | `extend` 만 | `extend` 뒤 `sessionRepository.save` (KDoc 의 락 설명 한 줄 보정) |
| `PersistToolConnectionHandler.upsert` (재연동) | `existing.reconnect` 만 | `reconnect` 뒤 `repository.save(existing)` |
| `PersistRefreshedTokenHandler.store` | `updateTokens` 만 | `updateTokens` 뒤 `repository.save(connection)` |
| `IssueSessionHandler`·`ResolveOAuthUserHandler` | `Session(…)`·`Account(…)` | `Session.create`·`Account.create` |

## 변경 감지 의존 지점 목록 (이 묶음)

위 표의 `DesktopAuthHandler` 6곳, `LogoutService`, `RefreshTokensService`, `PersistToolConnectionHandler`(재연동 분기), `PersistRefreshedTokenHandler` — 전부 비관적 락(`findBy…ForUpdate`)으로 읽은 뒤 바꾸는 자리이고 `save` 를 명시했다. 락은 그대로 걸리고 같은 트랜잭션의 `save` 가 잠긴 인스턴스를 갱신하므로 `RefreshTokensService` 의 「`@Version` 이 없어 락으로 막는다」 전제는 유지된다. 도메인 모델은 영속 컨텍스트에 붙어 있지 않아 `save` 를 빼면 **조용히 반영되지 않는다** — 새 상태 변경 서비스는 `save` 를 잊지 말 것.

`GetToolAccessTokenHandler` 는 읽기 전용(`findByWorkspaceIdAndProvider`, 잠금 없음)이라 변경 감지에 기대지 않는다.

## `save` 반환값을 쓰는 지점

- `IssueSessionHandler.issue`: `repository.save(Session.create(…))` 의 반환값에서 `session.id` 를 로그에 쓴다(`OAuth2 로그인 완료: …sessionId`). 전에는 넘긴 인스턴스에 id 가 채워졌지만 이제는 **반환값에만** 있다 — 반환값을 쓰고 있어 틀어지지 않는다
- `Fixtures.toolConnection`(테스트 지원): 포트 `ToolConnectionRepository.save` 의 반환 모델을 돌려주고 호출자가 `id` 를 쓴다
- 그 밖의 `save`(`ResolveOAuthUserHandler` 의 `Account`, `DesktopAuthHandler` 의 흐름 전부, `Logout`·`Refresh`·연동 저장)는 반환값을 버린다. 저장 뒤 같은 인스턴스를 읽는 곳은 없다(`DesktopAuthHandler.start` 도 반환값을 안 쓰고 평문 ticket 만 돌려준다)

## 테스트 준비 코드 변경 (단언 변경 0)

| 파일 | 변경 |
|---|---|
| `core` `SessionTest`·`LogoutServiceTest`·`DesktopAuthExpiryTest` | 생성자 → `create` |
| `core` `RefreshTokensServiceTest` | 생성자+`ReflectionTestUtils` → `Session.restore(createdAt=…)`, 저장 스텁 |
| `core` `LogoutServiceTest`·`RefreshTokensServiceTest`·`DesktopAuthExpiryTest`(교환 성공 케이스) | 모델이 영속 컨텍스트에 안 붙어 서비스가 `save` 를 부르므로 `every { …save(any()) } answers { firstArg() }` 스텁. 만료 거부 케이스에는 스텁을 안 둬 저장이 일어나면 실패한다 |
| `DesktopAuthHandlerIT`·`AccountRepositoryIT`·`AuthControllerApiTest`·`AuthSessionApiTest`·`AgentChatControllerApiTest`·`DisconnectToolServiceIT`·`GetToolAccessTokenHandlerIT`·`GetToolConnectionsServiceIT` | Spring Data 저장소에 넣는 값을 `…Entity.from(Model.create(…))` 로. 저장소를 직접 읽는 단언은 같은 프로퍼티 이름이라 그대로 |
| `Fixtures.toolConnection` | Spring Data 저장소 → 포트 `ToolConnectionRepository`(`saveAndFlush` → `save`) |

## 증거

| 기준 | 결과 |
|---|---|
| 세션 토큰 갱신·재사용 감지 테스트 단언 변경 없이 통과 | `RefreshTokensServiceTest`·`LogoutServiceTest`·`AuthControllerApiTest`·`AuthSessionApiTest`·`SessionTest` 전부 통과, 단언 0 변경 |
| 공용 계층에 auth·integration JPA 매핑 선언 없음 | `rg -l '^@(Entity\|Embeddable\|Converter\|MappedSuperclass)' core/src/main/kotlin/com/heymoa/auth core/src/main/kotlin/com/heymoa/integration` 결과 비어 있음. 영속 모듈에 위 대응표의 엔티티 4개 |
| 컨텍스트 기동·JPQL 검증 | 전체 `clean spotlessCheck build` 통과(통합 테스트 컨텍스트가 `@Query` 를 기동 때 검증) |
| 계약 해시 | `contract.sh compare` 차이 없음 (`openapi3.yml 2f7b0792…`, `asyncapi.yml 56b8892c…`) |
| 리스너 처리 시점 | `listeners.sh compare` 차이 없음 |
| 인벤토리 | `inventory.sh compare` 차이 없음 |
| 테스트 목록 | 기준 3024건 대비 감소·개명 0. 늘어난 것은 APP-949 의 `NotificationRepositoryImplIT` 2건뿐(이 이슈는 새 테스트 없음) |
| 마이그레이션 변경 | 0개 |

## 허용 목록 변화

- `src/test/resources/boundary/entity-declarations.txt`: 4줄 삭제(`auth/domain/Account.kt`·`DesktopAuthFlow.kt`·`Session.kt`, `integration/domain/ToolConnection.kt`), 추가 0
- 그 밖의 목록(`backward-imports.txt`·`common-ownership.txt`·`core-infra-imports.txt`)은 변화 없음. `core-infra-imports.txt` 의 `AuditableEntity` 줄은 아직 안 가른 다른 도메인이 쓴다

## 설계와 달라진 것

없습니다. 이슈 「하는 것」 두 항목을 그대로 했다. 이슈는 「저장 뒤 그 인스턴스를 읽는 지점」을 목록으로 남기라고 했고 위 절에 적었다.

## 범위 판단

- `DesktopAuthFlow.phase` 는 문자열 그대로 둔다(열거형으로 바꾸지 않음) — 동작 불변, 인증 규칙 변경 금지
- `agentdelegation` 의 OAuth 인가 저장소·크리덴셜 엔티티는 이 묶음이 아니다(이슈의 목록 = `auth`·`integration` 소스 트리)

## 남은 위험 · 충돌 가능 파일

- `harness/rules/architecture.md`(엔티티 절 첫 문장, 한 줄)·`src/test/resources/boundary/entity-declarations.txt`: 병렬 APP-976(I38)이 같은 파일의 다른 줄을 건드린다. 서로 다른 줄을 지운 충돌은 둘 다 지운 것이 정답
- `persistence/src/testFixtures/…/Fixtures.kt`: 생성자 인자 한 줄(`toolConnectionRepository`)과 import 가 바뀌었다. 형제 이슈가 같은 인자 목록을 건드리면 import 블록·생성자 인자에서 충돌할 수 있다
- `Fixtures.toolConnection` 은 `saveAndFlush` 에서 `save` 로 바뀌어 flush 가 암묵적이다. 트랜잭션 안에서 이 행을 네이티브 쿼리로 바로 읽는 테스트가 새로 생기면 flush 가 필요할 수 있다(현재 호출자는 JPQL·유니크 검증으로 통과)
- 도메인 모델의 `save` 누락은 컴파일이 못 잡는다. 이 묶음의 읽고 바꾸는 자리는 위 목록이 전부이고 통합 테스트(`DesktopAuthHandlerIT`·`PersistToolConnectionHandlerIT`·`GetToolAccessTokenHandlerIT`·`AuthControllerApiTest`)가 반영 여부를 본다
