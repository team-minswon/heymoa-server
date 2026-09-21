# 나가는 호출 경계 — 계측 하나와 상한 셋

- 이슈: [APP-661](https://linear.app/minswon/issue/APP-661)
- spec: docs `origin/docs/app-661/outbound-resilience:projects/_미분류/APP-661/spec.md` @ `7897c95`
- 프로젝트 브랜치: 없음 (이슈에 프로젝트가 없다. 선행 `APP-659` 도 같은 모양으로 integration 에 직접 들어갔다)
- APP 브랜치: `feature/app-661/outbound-resilience` ← `dev`
- 병합: APP → `dev` 를 PR 로, squash. PR 제목은 `[APP-661] …`. CI 가 PR 에서 같은 검증을 돈다
- 검증: `./gradlew spotlessCheck build`

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | **어긋나지 않는다.** REST 계약은 `XxxControllerDocsTest` 에서 생성되는데 이번 변경이 컨트롤러를 건드리지 않는다. WebSocket 계약(`asyncapi.yml`)도 해당 없다. 넷 중 유일하게 계약에 닿을 수 있는 것이 ③ 인데, `GetToolAccessTokenHandler` 는 내부 핸들러이고 던지는 예외 타입(`OAuthRefreshRequiredException`)이 바뀌지 않는다 |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | **일부는 잰 것, 일부는 코드에서 읽은 것이다.** 잰 것 — 나가는 커스텀 계측이 프로덕션에 도달하는 것과 계열 예산은 Grafana 조회로 확인했다. 읽은 것 — Hikari 상한, 재조회 주기와 배치 크기, 로그인 클라이언트의 기본 타임아웃은 코드·설정·바이트코드에서 읽었다. **아직 안 잰 것** — 「요청 factory 구현에 따라 대기가 배로 나온다」는 검증 중 관측됐고 우리 경로에서는 재현하지 않았다. 순서 5 에서 잰다 |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 모두 확인했나 | **셋을 확인했다.** ① 인터셉터는 주입된 `RestClient.Builder` 를 쓰는 클라이언트 전부에 걸린다 — `HeymoaAiApi` · `PyannoteApi` · `AgentChatAiClient` · `OAuthTokenClient`. ③ 은 `ToolCredentialsHandler` 가 provider 를 순회하며 부르는 것이 유일한 호출자다. ④ 는 마이그레이션이 필요하고(열 추가) 질의 `findStaleSubmitted` 와 그 테스트가 같이 움직인다. 테스트 더블은 `MockServers` 셋을 그대로 쓴다 — 새로 세우지 않는다 |
| 되돌리기 | 복구 비용은 얼마인가 | **①②③ 은 커밋 revert 로 끝난다.** ④ 만 마이그레이션이 남는데 열 추가라 기존 행을 덮지 않고, 되돌릴 때 열을 남겨 둬도 동작에 영향이 없다 |
| 사람에게 물은 것 | spec 의 열린 질문에 답이 났나 | **하나는 여기서 닫았고 둘은 순서 안에서 닫는다.** 닫은 것 — 로그인 경로에 꽂을 자리는 **둘이 아니라 셋**이다(아래 표). 남은 것 — 결과 분류에서 타임아웃과 연결 거부를 예외로 가를 수 있는지는 순서 1 에서 실제 예외를 찍어 정한다. 대기가 배로 나오는 현상은 순서 5 에서 잰다. **사용자 결정이 필요한 것은 없다** |

## 건드리는 것

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| `common/infra/http/OutboundHttpLoggingInterceptor.kt` | 나가는 호출의 시작·응답·실패를 로그로 남긴다. `sanitize()` 가 `host:port/path` 를 만든다 | 같은 자리에서 카운터도 올린다. **태그의 상대는 host 만 쓴다** — `sanitize()` 결과에는 `/jobs/{jobId}` 처럼 식별자가 든 경로가 섞여 계열이 무한히 늘어난다. 로그는 지금처럼 경로를 남긴다 |
| `common/infra/http/OutboundCallMetrics.kt` | (신규) | 카운터 하나를 들고 결과를 분류한다. 주입받은 `MeterRegistry` 에 등록한다 |
| `auth/presentation/api/security/SecurityConfig.kt` | `oauth2Login { }` 이 엔드포인트를 커스터마이즈하지 않는다 | 토큰 교환·userinfo 클라이언트를 상한이 있는 것으로 바꾼다 |
| `auth/infra/OAuth2LoginClientConfig.kt` | (신규) | 로그인 경로 셋이 쓸 클라이언트를 만든다. `HttpClientSettings` 를 받아 전역 나가는 타임아웃과 같은 값에서 출발한다 |
| `integration/application/GetToolAccessTokenHandler.kt` | `@Transactional` 안에서 행을 `FOR UPDATE` 로 잡고 그 상태로 HTTP 를 부른다 | 만료가 아니면 아무것도 잠그지 않는다. 갱신은 자기 트랜잭션을 가진 핸들러로 뗀다 |
| `integration/application/RefreshToolAccessTokenHandler.kt` | (신규) | 갱신만 맡는다. 잠금은 쓰기 직전에만 |
| `diarization/application/RecoverStaleDiarizationJobsService.kt` | 실패를 `runCatching` 으로 삼키고 다음 주기에 같은 건을 다시 부른다 | 실패하면 다음 시도 시각을 뒤로 민다 |
| `diarization/domain/DiarizationJob.kt` | 시도 이력이 없다 | 다음 시도 시각과 시도 횟수를 갖는다 |
| `diarization/infra/persistence/DiarizationJpaRepositories.kt` | `findStaleSubmitted` 가 제출 시각만 본다 | 다음 시도 시각이 지난 것만 고른다 |
| `db/migration/V…__diarization_job_retry.sql` | (신규) | 열 둘을 더한다. 기존 행의 기본값은 지금 동작과 같게 둔다 |

**③ 은 새로 쓰지 않는다.** `feature/resilience4j-도입` 의 `919d25fb` 가 같은 자리를 이미 고쳤다 — 그 커밋을 가져와 Boot 4 기준으로 맞춘다.

## 순서

### 1. 나가는 호출을 결과별로 세는 카운터

- 바꾸는 것: `OutboundCallMetrics` 신설, `OutboundHttpLoggingInterceptor` 가 응답·예외 자리에서 그것을 부른다. 결과는 성공·클라이언트 오류·한도·서버 오류·타임아웃·연결 실패로 가른다. 한도는 상태 코드 429 와 `Retry-After` 헤더를 가진 응답이다
- 가르기 전에 **실제 예외를 먼저 본다.** 타임아웃과 연결 실패를 예외 타입으로 못 가르면 한 칸으로 합치고 그 사실을 KDoc 에 적는다
- 검증: `./gradlew test --tests '*OutboundCall*' --tests '*OutboundHttpLogging*'`
- 되돌리기: 이 커밋만 revert 하면 원상복구된다. 로그 동작은 안 건드린다

### 2. 로그인 경로의 상한

- 바꾸는 것: `OAuth2LoginClientConfig` 신설, `SecurityConfig` 의 `oauth2Login` 이 그것을 쓴다. 꽂는 자리가 **셋**이다

| 무엇 | 어디에 |
|---|---|
| 인가 코드 → 토큰 교환 | `RestClientAuthorizationCodeTokenResponseClient.setRestClient(...)` |
| userinfo 조회 | `DefaultOAuth2UserService.setRestOperations(...)` |
| OIDC userinfo 조회 | `OidcUserService.setOauth2UserService(...)` 에 위의 것을 넣는다 |

- 셋 중 하나만 꽂으면 나머지가 상한 없이 남는다. Google 은 OIDC 이므로 세 번째가 실제로 타는 경로다
- 검증: `./gradlew test --tests '*OAuth2LoginClient*'` — 상대를 설정값보다 오래 붙잡아 두고 소켓으로 잰다. 토큰 교환과 userinfo 를 각각 잰다
- 되돌리기: 커밋 revert. 되돌리면 상한이 없는 상태로 돌아간다

### 3. 토큰 갱신을 잠금 밖으로

- 바꾸는 것: `919d25fb` 를 가져온다. `GetToolAccessTokenHandler` 는 만료가 아니면 잠그지 않고, 갱신은 `RefreshToolAccessTokenHandler` 가 자기 트랜잭션에서 한다
- 동시 갱신이 겹칠 때 결과가 유실되지 않는지를 검사로 고정한다. 이 이슈에서 **유일하게 조용히 틀릴 수 있는 곳**이다
- 검증: `./gradlew test --tests '*ToolAccessToken*'`
- 되돌리기: 커밋 revert

### 4. 화자 분리 재조회 백오프

- 바꾸는 것: 마이그레이션으로 열 둘을 더하고, `DiarizationJob` 이 실패 시 다음 시도 시각을 미루며, `findStaleSubmitted` 가 그 시각을 본다. 간격은 아웃박스와 같은 모양을 쓴다 — 지수로 늘리고 상한을 둔다
- 마이그레이션 번호는 `date +V%Y%m%d_%H%M__` 로 만든다. 기존 행의 기본값은 **지금 즉시 시도 가능**으로 둬서 배포 직후 동작이 달라지지 않게 한다
- 검증: `./gradlew test --tests '*Diarization*'`
- 되돌리기: 커밋 revert. 열은 남지만 아무도 안 읽으면 영향이 없다

### 5. 관측된 대기 배증 현상 확인

- 바꾸는 것: 코드가 아니라 **측정**이다. 요청 factory 구현별로 설정값과 실제 대기를 재서, 상태 줄만 읽는 호출 모양에서도 배로 나오는지 본다
- 재현되면 그 클라이언트의 실질 상한이 설정의 두 배이므로 여기서 고친다. 재현 안 되면 그 사실을 KDoc 한 줄로 남기고 넘어간다
- 검증: 측정 결과를 PR 본문에 적는다
- 되돌리기: 해당 없음

## 마지막 관문

`./gradlew spotlessCheck build` 를 PR 올리기 직전에 통째로 한 번 돈다. 단계마다는 해당 테스트만 돌린다.

PR 에서 CI 가 같은 것을 돌지만 **로컬이 먼저**다. CI 가 잡으면 이미 올린 뒤이고 되돌리는 커밋이 하나 더 남는다.

`./gradlew clean openapi3` 도 한 번 돌려 계약이 안 바뀐 것을 확인한다. 컨트롤러를 안 건드렸으므로 diff 가 없어야 하고, 있으면 예상 못 한 곳을 건드린 것이다.

## 안 하는 것

- **차단기.** 순서 1 의 숫자를 보고 별도 이슈로 단다. 그때 이름을 `host:port` 로 잡으면 안 된다는 것과 4xx 중 한도를 세야 한다는 것이 이미 정해져 있다
- **`@ConcurrencyLimit`.** 자리는 `AgentChatAiClient` 가 맞지만 측정 뒤다
- **`spring.http.serviceclient.<그룹>` 전환.** 나가는 다섯 중 둘만 닿고 조용한 실패 모드가 둘 생긴다
- **`register-health-indicator` 줄 정리.** Boot 4 에서 이미 무효인데, 지우는 것은 차단기를 달 때 같이 본다
- **접수는 2xx 인데 콜백이 안 오는 경우의 감지.** 이번 측정으로도 안 잡힌다. 별도 장치가 필요하다
