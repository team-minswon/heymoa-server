# 나가는 호출 경계 — 계측 하나, 차단기 셋, 상한 둘

- 이슈: [APP-661](https://linear.app/minswon/issue/APP-661)
- spec: docs `origin/docs/app-661/outbound-resilience:projects/_미분류/APP-661/spec.md` @ `45dc4f5`
- 프로젝트 브랜치: 없음 (이슈에 프로젝트가 없다. 선행 `APP-659` 도 같은 모양으로 integration 에 직접 들어갔다)
- APP 브랜치: `feature/app-661/outbound-resilience` ← `dev`
- 병합: APP → `dev` 를 PR 로, squash. PR 제목은 `[APP-661] …`. CI 가 PR 에서 같은 검증을 돈다
- 검증: `./gradlew spotlessCheck build`

이 plan 은 두 번 고쳐 썼다. 첫 판은 「측정과 상한만, 차단기는 다음 이슈」였고, 구현 도중
사용자 결정으로 차단기가 들어오고 백오프 방식이 바뀌었다. 무엇이 왜 달라졌는지는 spec 의
「검토한 다른 안」과 Linear 의 ③ 댓글에 있다. 여기는 **실제로 밟은 순서**만 적는다.

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | **어긋나지 않는다.** 컨트롤러를 건드리지 않았고 `./gradlew clean openapi3` 결과가 경로·스키마 수까지 같다. WebSocket 계약도 해당 없다 |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | **계열 예산은 Grafana 조회로 잰 것, 나머지는 코드·바이트코드에서 읽은 것이다.** 차단기 문턱은 **잰 값이 아니다** — spec 이 그렇게 적고, 그 근거를 내보내는 것이 이 이슈다. 로그인 클라이언트가 `static` 빌더라는 것과 Security 가 JWK 에만 타임아웃을 준다는 것은 jar 를 까서 확인했다. Apache HttpClient 5 의 기본 재시도는 차단기 검사가 멎는 것으로 발견했다 |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 모두 확인했나 | **호출부 넷을 확인했다** — `CallNotPermittedException` 이 닿는 자리를 catch 타입으로 전수 찾았다. 마이그레이션은 없다. 테스트 더블은 `MockServers` 를 그대로 쓰고, 회로는 `MockServerResetExtension` 이 매 검사 전에 닫는다 — 안 그러면 fail-fast 기본 응답(503)이 다른 검사의 회로를 연다 |
| 되돌리기 | 복구 비용은 얼마인가 | **전부 커밋 revert 로 끝난다.** 데이터 변경이 없다. 차단기만 설정 한 줄로도 무력화된다 |
| 사람에게 물은 것 | spec 의 열린 질문에 답이 났나 | **셋 다 구현에서 닫혔다.** spec 「열린 질문」에 답을 적었다. 사용자 결정 넷 — 차단기를 넣는다, heymoa-ai·pyannote·채팅에만, 애노테이션으로, ①②③ 을 이 이슈에서 처리한다 |

## 건드리는 것

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| `build.gradle.kts` | r4j 없음, AOP 스타터 없음, 테스트 보안 의존성이 raw `spring-security-test` | `resilience4j-spring-boot4` · `spring-boot-starter-aspectj` · `spring-boot-starter-security-test` |
| `application.yml` | 나가는 타임아웃과 JDK factory 고정만 | `resilience4j.circuitbreaker` 블록 — 기본과 인스턴스 셋 |
| `common/infra/http/OutboundOutcome.kt` | (신규) | 결과 일곱 칸. `Retry-After` 를 5xx 보다 먼저 본다 |
| `common/infra/http/OutboundCallMetrics.kt` | (신규) | 주입 `MeterRegistry` 에 카운터. 태그는 호스트까지 |
| `common/infra/http/OutboundHttpLoggingInterceptor.kt` | 로그만 | 같은 자리에서 카운터를 올린다 |
| `analysis/infra/ai/HeymoaAiApi.kt` · `diarization/infra/pyannote/PyannoteApi.kt` | 선언형 인터페이스 | 메서드에 `@CircuitBreaker` |
| `agentchat/infra/ai/AgentChatAiClient.kt` | 상태 코드를 자기 예외로 번역 | `start`·`resume` 에 `@CircuitBreaker` — private 메서드에 달면 자기 호출이라 프록시를 안 지난다 |
| `agentchat/infra/ai/AgentChatCircuitBreakerConfig.kt` | (신규) | 채팅 회로의 실패 술어 |
| `project/…/DispatchProjectAnalysisRequestHandler.kt` · `agentchat/…/SendAgentChatMessageService.kt` | `RestClientException` 만 잡는다 | `CallNotPermittedException` 도 잡아 기존 503 경로 / `UPSTREAM_ERROR` 로 |
| `diarization/domain/DiarizationJob.kt` | `releaseLease()` 가 lease 칸만 비운다 | `releaseLease(owner)` 는 단계를 `READY` 로 되돌리고 내 lease 일 때만. 앞으로 나아간 단계에서 칸만 비우는 것은 `clearLease()` 로 가른다 |
| `diarization/application/DiarizationJobStateHandler.kt` | `Claimed(jobId, noteId)` | `Claimed` 가 owner 를 든다. `releaseLease(jobId, owner)` 를 잠금 아래에서 |
| `diarization/application/AssembleDiarizationJobService.kt` | 실패는 전부 `FAILED` 마감 | 차단은 lease 를 놓고 다음 주기로 |
| `diarization/application/RecoverStaleDiarizationJobsService.kt` | 실패를 삼키고 다음 건으로 | 회로가 열렸으면 주기를 접는다 |
| `common/presentation/api/security/oauth2/OAuth2LoginHttpClientConfig.kt` | (신규) | 토큰 교환·userinfo·OIDC 위임 빈 셋. 주입 빌더로 만든다 |
| `integration/application/GetToolAccessTokenHandler.kt` | `@Transactional` 안에서 잠그고 HTTP | 트랜잭션 없음. 읽고 → 나가고 → 저장 핸들러로 |
| `integration/application/PersistRefreshedTokenHandler.kt` | (신규) | 짧은 잠금 안에서 재확인하고 저장 |
| `support/mockserver/MockServerResetExtension.kt` | 목 서버만 비운다 | 회로도 닫는다 |

## 순서

각 단계가 커밋 하나다. 검사는 그 단계 것만 돌리고, 마지막에 통째로 한 번 돈다.

### 1. 계획 문서

- 바꾸는 것: 이 파일
- 검증: 없음
- 되돌리기: 해당 없음
- ⚠️ `.git/info/exclude` 에 `PLAN.md` 패턴이 있고 macOS 는 대소문자를 안 가려 `plan.md` 가 조용히 제외된다. `git add -f` 로 넣는다. `git status` 가 「clean」이라고 해도 믿지 않는다

### 2. 나가는 호출을 상대별·결과별로 센다

- 바꾸는 것: `OutboundOutcome` · `OutboundCallMetrics` 신설, 인터셉터가 응답·예외 자리에서 부른다
- 검증: `./gradlew test --tests '*OutboundCallMetricsIT'` — 진짜 소켓으로 결과 여덟 경우. 상태 줄까지만 보므로 **본문에서 멎는 상대는 성공으로 세어진다**는 한계도 검사로 못박는다 (본문까지 감싸면 SSE passthrough 가 전부 타임아웃으로 잡힌다)
- 되돌리기: 커밋 revert

### 3. heymoa-ai 와 pyannote 로 나가는 호출에 차단기를 단다

- 바꾸는 것: 의존성 둘, yml 블록, `HeymoaAiApi`·`PyannoteApi` 에 애노테이션, 호출부 둘의 catch, `MockServerResetExtension`
- 검증: `./gradlew test --tests '*OutboundCircuitBreakerIT'` — **`AopAutoConfiguration` 을 컨텍스트에 넣어야 한다.** r4j 자동설정은 애스펙트 빈만 내고 auto-proxy creator 는 이쪽이 등록한다. 빼면 애스펙트가 존재하지만 아무도 안 불러서 「4xx 는 회로를 안 연다」가 **차단기가 아예 안 돌아서** 초록이 된다. 그래서 `numberOfBufferedCalls` 도 단언한다. factory 는 JDK 로 박는다 — 안 박으면 Apache 가 잡혀 503 을 한 번 더 보내고 목 큐가 빈다
- 되돌리기: 커밋 revert

### 4. 에이전트 채팅 디스패치에도 차단기를 단다

- 바꾸는 것: `AgentChatAiClient` 애노테이션, `AgentChatCircuitBreakerConfig`, `SendAgentChatMessageService` 의 실패 코드 분기
- 검증: `./gradlew test --tests '*AgentChatCircuitBreakerIT' --tests '*SendAgentChatMessageServiceTest'` — 후자는 `CircuitBreaker.ofDefaults` 를 열어서 **진짜 예외를 받아** 단언한다. 손으로 만들면 생성자 시그니처를 되읽는 거울이다
- 되돌리기: 커밋 revert

### 5. 열린 회로가 영구 실패로 굳지 않게 한다

- 바꾸는 것: `AssembleDiarizationJobService` 가 차단 시 lease 를 놓는다
- 검증: `./gradlew test --tests '*AssembleDiarizationJobServiceIT'`
- 되돌리기: 커밋 revert
- 🔴 이 단계가 **새 버그를 만들었다** — 단계를 안 되돌려 잡이 영구히 멈췄고, owner 확인 없이 남의 lease 를 지웠다. codex 가 잡았다. 순서 7 에서 고친다

### 6. 보안 테스트 의존성을 Boot 4 스타터로 옮긴다

- 바꾸는 것: `build.gradle.kts` 한 줄
- 검증: `./gradlew spotlessCheck build` — `@WebMvcTest` 31개가 새 스타터의 `WebMvcTest.includes` 와 `AbstractWebTest` 의 `@Import(SecurityConfig)` 가 겹쳐도 무사한지가 검증 대상이다
- 되돌리기: 커밋 revert

### 7. 놓은 lease 가 잡을 영구히 묶던 것을 고친다

- 바꾸는 것: `DiarizationJob.releaseLease(owner)` 가 `READY` 로 되돌리고 내 lease 일 때만, `clearLease()` 를 가른다. `Claimed` 에 owner. 핸들러가 `findByIdForUpdate` 로 잠그고 놓는다
- 검증: `./gradlew test --tests '*DiarizationJobStateHandlerIT'` — `claim → releaseLease → claim` 을 실제 DB 로. **고치기 전 코드로 이 검사가 빨개지는 것을 눈으로 봤다**
- 되돌리기: 커밋 revert 하면 순서 5 의 버그로 돌아간다. 둘을 같이 되돌린다

### 8. `Retry-After` 를 든 5xx 를 한도로 센다

- 바꾸는 것: `OutboundOutcome.of(response)` 의 분기 순서
- 검증: `./gradlew test --tests '*OutboundCallMetricsIT'` — 고치기 전 순서로 빨개지는 것을 봤다
- 되돌리기: 커밋 revert

### 9. 회로가 열리면 재조회 주기를 접는다

- 바꾸는 것: `RecoverStaleDiarizationJobsService` 의 `onFailure`
- 검증: `./gradlew test --tests '*RecoverStaleDiarizationJobsServiceIT'` — 회로를 열어 두고 남은 잡에 요청이 안 가는 것을 상대의 요청 수로
- 되돌리기: 커밋 revert

### 10. Google 로그인의 나가는 호출에 상한을 단다

- 바꾸는 것: `OAuth2LoginHttpClientConfig` 신설
- 검증: `./gradlew test --tests '*OAuth2LoginHttpClientConfigIT'` — 상대를 설정값보다 오래 붙잡아 두고 소켓으로 잰다. 그리고 **정상 응답을 파싱한다** — 컨버터를 같이 안 옮기면 여기서 빨개진다. `static` 빌더로 되돌려 빨개지는 것을 봤다
- 되돌리기: 커밋 revert 하면 상한이 없는 상태로 돌아간다

### 11. 토큰 갱신을 잠금 밖으로 뺀다

- 바꾸는 것: `GetToolAccessTokenHandler` 에서 `@Transactional` 을 떼고, `PersistRefreshedTokenHandler` 신설
- 검증: `./gradlew test --tests '*GetToolAccessTokenHandlerIT'` — 기존 넷에 「뒤늦은 결과로 덮지 않는다」를 더한다
- 되돌리기: 커밋 revert

### 12. 프록시 뒤 요청 복원을 명시하고 앱은 `remoteAddr` 만 읽는다

- 바꾸는 것: 기본 문서에 `server.forward-headers-strategy: native`(prod 전용이 아니다 — test 도 같은 밸브를 지나야 검사가 실제를 본다), `clientIpOf` 를 `remoteAddr` 한 줄로, `AuthControllerDocsTest` 에서 `X-Forwarded-For` 요청 헤더 문서화 제거
- 검증: `./gradlew test --tests '*ClientIpTest' --tests '*AuthControllerApiTest'` — 후자가 진짜 톰캣에 위조 헤더(`1.2.3.4, 203.0.113.7`)를 보내 세션에 오른쪽 주소가 남는지 본다. **`forward-headers-strategy` 를 `none` 으로 바꾸면 빨개지는 것을 봤다**
- 계약: `./gradlew clean openapi3` diff 가 그 헤더 파라미터 7줄. docs 미러 `721bd50`. web 사본 + `pnpm orval` 은 finalize 에서
- 되돌리기: 커밋 revert. 되돌리면 IP 위조가 다시 통한다

## 마지막 관문

`./gradlew spotlessCheck build` 를 PR 올리기 직전과 리뷰 반영 뒤에 통째로 돈다. `./gradlew clean openapi3` 도 한 번 돌려 경로·스키마 수가 안 바뀐 것을 확인한다.

`codex exec review --base dev` 를 돌리고 P1·P2 를 고친 뒤 다시 돈다. 첫 회차의 P2 넷이 순서 7·8·9 다.

## 안 하는 것

- **`@ConcurrencyLimit`.** spec 「동시 실행 상한」
- **회로 알람.** spec 「범위 밖」. 배포 뒤 Grafana Usage 확인과 같이
- **pyannote 제출·조회 회로 분리.** spec 「범위 밖」
- **`server.tomcat.max-parameter-count` 명시.** 영향이 없는 값을 설정에 적으면 정본이 둘이 된다
