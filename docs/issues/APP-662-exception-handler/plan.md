# 예외 핸들러 재설계 — 끊김 하나, 레벨 정책 하나, 새는 타입 셋

- 이슈: [APP-662](https://linear.app/minswon/issue/APP-662)
- spec: docs `origin/docs/app-662/exception-handler:projects/_미분류/APP-662/spec.md` @ `d5c0f2b`
- 프로젝트 브랜치: 없음 (이슈에 프로젝트가 없다. APP-659·661 과 같은 모양으로 integration 에 직접 들어간다)
- APP 브랜치: `feature/app-662/exception-handler` ← `dev`
- 병합: APP → `dev` 를 PR 로, squash. PR 제목은 `[APP-662] …`. CI 가 PR 에서 같은 검증을 돈다
- 검증: `./gradlew spotlessCheck build`

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | **어긋나지 않는다.** 오류 봉투(`success`·`error.code`·`error.message`·`error.details`)와 기존 코드 문자열은 그대로다. `AppErrorType` 에 값이 늘지만 `openapi3-server.yml` 은 DocsTest 가 문서화한 예시만 싣는다 — 새 코드를 문서화하는 DocsTest 를 이번에 안 만들므로 **계약 파일은 diff 0 이어야 한다.** spec 성공 기준의 「새 오류 코드가 실린다」는 이 결정으로 「diff 없음」으로 바뀐다. finalize 에서 spec 을 고친다 |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | **30일 건수는 Loki 로 잰 것**(2026-08-23 ~ 09-22, `service_name="heymoa-server"`, `detected_level` 과 `scope_name` 으로 집계). Jackson 3·Spring 7 의 예외 감싸기와 `ErrorResponse` 구현체 11종은 gradle 캐시의 jar 를 `javap` 으로 읽었다. `DisconnectedClientHelper` 가 `DataAccessException`·`RestClientException` 을 안은 사슬은 끊김으로 **안 본다**는 것도 같은 방법으로 확인했다 — DB 의 connection reset 이 클라이언트 끊김으로 오인되지 않는다 |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 모두 확인했나 | 핸들러를 `@Import` 하는 곳은 `AbstractWebTest` 하나. `handleAsyncRequestNotUsable` 을 직접 부르는 테스트는 `GlobalExceptionHandlerDisconnectTest` 하나 — 캐치올 경유로 바꾼다. `AppResponseWriter`(Security 필터 경로)는 핸들러를 안 거치므로 손대지 않는다. 마이그레이션 없음. `PackageLayoutTest` 는 `src/main` 만 훑어 test 스코프 컨트롤러는 걸리지 않는다 |
| 되돌리기 | 복구 비용은 얼마인가 | **커밋 revert 로 끝난다.** 데이터·스키마 변경 없음. 설정 변경은 Hibernate 로거 레벨 한 줄 |
| 사람에게 물은 것 | spec 의 열린 질문에 답이 났나 | 매핑 위치는 사용자가 「핸들러에 그대로」로 정했다(spec 반영 `d5c0f2b`). `IllegalArgumentException → 400` 은 유지하고 관측 뒤 정한다. 새 코드의 DocsTest 는 **만들지 않는다**(위 계약 줄) |

## 건드리는 것

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| `common/presentation/api/GlobalExceptionHandler.kt` | 핸들러 10개. 캐치올이 끊김을 ERROR 로, 4xx 전부 WARN, `ErrorResponse` 3종만 처리 | 핸들러 6개. 캐치올 맨 앞 끊김 분기, `BaseException` 레벨을 status 로, `ErrorResponse` 한 핸들러, 409·503 핸들러. `handleAsyncRequestNotUsable` 은 캐치올에 흡수 |
| `common/presentation/api/response/AppErrorType.kt` | 도메인별 코드만 | 범용 코드 추가: `CONFLICT`·`SERVICE_UNAVAILABLE`·`METHOD_NOT_ALLOWED`·`UNSUPPORTED_MEDIA_TYPE`·`PAYLOAD_TOO_LARGE`. 상태 → 코드 함수 `fromStatus` |
| `common/presentation/api/GlobalExceptionHandlerDisconnectTest.kt` | `handleAsyncRequestNotUsable` 직접 호출 | 캐치올 `handleException` 경유. SSE 끊김·JSON 끊김·맨 `ClientAbortException`·끊김 아닌 `AsyncRequestNotUsable`(WARN)·진짜 직렬화 실패(ERROR) |
| `common/presentation/api/GlobalExceptionHandlerLevelTest.kt` | (신규) | 레벨 정책 단위 검사: 4xx INFO, `logsStackTrace` WARN+스택, 5xx 매핑 WARN, 409·503 핸들러 |
| `common/presentation/api/BaseExceptionMappingTest.kt` | (신규) | `BaseException` 구체 하위 클래스를 클래스패스에서 찾아 전부 `when` 의 명시 가지로 가는지 |
| `common/presentation/api/GlobalExceptionHandlerWebTest.kt` | (신규, `AbstractWebTest`) | MockMvc 로 405·415 가 봉투와 함께 오고 로그가 INFO 인지 |
| `common/presentation/api/GlobalExceptionHandlerApiTest.kt` + `support/LargeJsonController.kt` (test 스코프) | (신규, `AbstractApiTest`) | 실제 Tomcat 에 소켓으로 붙어 상태줄만 읽고 닫는다. ERROR 0줄, INFO 한 줄 |
| `project/application/exception/ProjectKnowledgeTraversalInvalidException.kt` | 매핑에 없음 | `when` 에 `BAD_REQUEST` 로 명시 |
| `transcription/application/StartTranscriptionSessionService.kt` | 제약 위반이 그대로 올라감 | `uk_transcription_sessions_note_open` 위반을 `ActiveTranscriptionSessionException` 으로 |
| `transcription/application/StartTranscriptionSessionServiceTest.kt` | (신규, mockk) | 저장이 그 제약으로 실패하면 409 예외, 다른 제약이면 그대로 |
| `src/main/resources/application.yml` (**prod 문서**) | Hibernate 로거 설정 없음 | `logging.level.org.hibernate.engine.jdbc.spi.SqlExceptionHelper: "OFF"`. WARN 은 문턱이라 ERROR 를 못 막고, 로컬·검사에서는 이 로거가 실패한 SQL 을 보여주는 유일한 자리다 |

배치 결정: `LargeJsonController` 는 `src/test/kotlin/com/heymoa/support/` 에 둔다. `@SpringBootTest` 가 `com.heymoa` 를 훑으므로 `@RestController` 만 붙이면 뜬다. 운영 코드에 시험용 엔드포인트를 두지 않는다. Security 가 막지 않도록 `/internal/**` 가 아닌 `permitAll` 경로 아래에 두거나 인증 쿠키를 붙인다 — `AuthControllerApiTest` 가 쿠키 붙이는 방법을 이미 갖고 있다.

## 순서

각 단계는 테스트를 먼저 쓰고 빨간 것을 본 뒤 초록으로 만든다.

실제로는 4·5·6 이 커밋 하나로 들어갔다 — 레벨 정책 검사가 `handleErrorResponse` 를 같이 부르는 바람에 셋을 갈라 초록을 만들 수 없었다. 그 뒤 리뷰 세 벌(적대적 에이전트 둘 · codex 두 회차)의 지적을 커밋 둘로 얹었다. **무엇이 왜 뒤집혔는지는 spec 의 「제약 위반은 발생 지점이 접는다」·「끊김 판정은 스프링 헬퍼보다 한 겹 좁다」 절과 Linear ③ 댓글에 있다.**

### 1. 매핑 누락 테스트와 첫 빨간 불

- 바꾸는 것: `BaseExceptionMappingTest` — `ClassGraph`/`Reflections` 없이 `src/main/kotlin` 을 걸어 `: BaseException(` 을 잇는 클래스 이름을 모으고, 핸들러 소스의 `is <이름> ->` 가지가 있는지 본다(`PackageLayoutTest` 와 같은 소스 훑기). 빨간 것: `ProjectKnowledgeTraversalInvalidException`. 그다음 `when` 에 넣는다
- 검증: `./gradlew test --tests '*BaseExceptionMappingTest*'`
- 되돌리기: 이 커밋만 revert 하면 된다

### 2. 캐치올의 끊김 분기와 직렬화 실패 구분

- 바꾸는 것: `GlobalExceptionHandlerDisconnectTest` 를 캐치올 경유로 다시 쓴다. 다섯 경우 — SSE 의 `AsyncRequestNotUsableException(cause=IOException("Broken pipe"))` INFO · JSON 의 `HttpMessageNotWritableException(cause=JacksonIOException(cause=IOException("Broken pipe")))` INFO · 맨 `ClientAbortException` INFO · 원인이 끊김이 아닌 `AsyncRequestNotUsableException` WARN · `HttpMessageNotWritableException(cause=RuntimeException)` ERROR 에 「직렬화」. 핸들러: 캐치올이 `HttpServletRequest` 를 받고, 끊김이면 INFO 후 `null` 반환(응답 안 씀). `handleAsyncRequestNotUsable` 삭제
- 검증: `./gradlew test --tests '*GlobalExceptionHandlerDisconnectTest*'`
- 되돌리기: 커밋 revert

### 3. 실제 Tomcat 으로 끊김을 잰다

- 바꾸는 것: `SlowJsonController`(test 스코프) 가 소켓 버퍼보다 큰 JSON 을 돌려준다. `GlobalExceptionHandlerApiTest` 가 `Socket` 으로 GET 을 보내고 상태줄만 읽은 뒤 닫는다. 서버 쪽 `ListAppender` 로 핸들러 로거를 잡아 ERROR 0·INFO 1·메시지에 경로와 `Broken pipe` 를 단언. 단계 2 를 revert 하면 이 검사가 빨갛다는 것을 한 번 본다
- 검증: `./gradlew test --tests '*GlobalExceptionHandlerApiTest*'`
- 되돌리기: 커밋 revert. 단계 2 없이 이 커밋만 있으면 빨갛다

### 4. 레벨 정책 — `BaseException` 과 검증 핸들러

- 바꾸는 것: `GlobalExceptionHandlerLevelTest` — `InvalidRefreshTokenException` INFO·401, `OAuthExchangeException` WARN+스택, `ProjectKnowledgeUnavailableException`(503 매핑) WARN, `MethodArgumentNotValidException`·`HttpMessageNotReadableException`·`IllegalArgumentException`·`NoResourceFoundException` INFO. 핸들러: `handleBaseException` 이 `errorType.status` 로 레벨을 고른다. 로그 한 줄 모양을 통일한다(예외 이름·상태·메서드 경로·메시지). 모든 핸들러가 `HttpServletRequest` 를 받는다
- 검증: `./gradlew test --tests '*GlobalExceptionHandler*'`
- 되돌리기: 커밋 revert

### 5. Spring `ErrorResponse` 한 핸들러와 범용 코드

- 바꾸는 것: `AppErrorType` 에 범용 다섯과 `fromStatus(HttpStatusCode)`. `GlobalExceptionHandlerWebTest`(MockMvc) — 존재하는 GET 경로에 `PUT` → 405 `METHOD_NOT_ALLOWED` 봉투, `text/plain` 본문으로 POST → 415, 둘 다 INFO. 핸들러: `@ExceptionHandler(ErrorResponse::class)` 가 `getStatusCode()` 로 코드를 고른다. 기존 `MethodArgumentNotValid`·`HandlerMethodValidation`·`MissingServletRequestParameter`·`MethodArgumentTypeMismatch`·`NoResourceFound` 개별 핸들러는 이 하나로 접는다(`MethodArgumentTypeMismatchException` 은 `ErrorResponse` 가 아니므로 `IllegalArgumentException` 쪽에 남긴다 — 그 부모가 `TypeMismatchException` 이라 400 핸들러에 같이 둔다)
- 검증: `./gradlew test --tests '*GlobalExceptionHandler*'`
- 되돌리기: 커밋 revert

### 6. 409·503 핸들러

- 바꾸는 것: `GlobalExceptionHandlerLevelTest` 에 `PessimisticLockingFailureException` → 503 WARN+스택, `QueryTimeoutException` → 503, `OptimisticLockingFailureException` → 409 WARN+스택. 핸들러 둘. `OptimisticLockingFailureException` 이 `TransientDataAccessException` 아래 있으므로 409 핸들러에 명시해 그쪽이 이긴다. **`DataIntegrityViolationException` 은 409 로 받지 않는다** — 리뷰에서 뒤집혔다(spec 참조). 핸들러까지 온 제약 위반은 500 + ERROR 다
- 검증: `./gradlew test --tests '*GlobalExceptionHandlerLevelTest*'`
- 되돌리기: 커밋 revert

### 7. 세션 시작 경합과 Hibernate 로거

- 바꾸는 것: `StartTranscriptionSessionServiceTest`(mockk) — `save` 가 `DataIntegrityViolationException(cause=ConstraintViolationException(constraintName="uk_transcription_sessions_note_open"))` 을 던지면 `ActiveTranscriptionSessionException`, 다른 제약이면 원래 예외. 서비스에 제약 이름 판정을 넣는다(`ProjectAnalysisCaptureRace` 와 같은 모양, 이름은 `OpenSessionRace`). `application.yml` 기본 문서에 Hibernate 로거 WARN
- 검증: `./gradlew test --tests '*StartTranscriptionSession*'`
- 되돌리기: 커밋 revert

### 8. 계약 확인

- 바꾸는 것: 없음. `./gradlew clean openapi3` 결과를 docs `contracts/specs/openapi3-server.yml` 과 diff. 0 이어야 한다. 0 이 아니면 어느 DocsTest 가 왜 바뀌었는지 보고 멈춘다
- 검증: `./gradlew clean openapi3 && diff build/api-spec/openapi3.yml ../../docs/contracts/specs/openapi3-server.yml`
- 되돌리기: 해당 없음

## 마지막 관문

`./gradlew spotlessCheck build` 를 8 이 끝난 뒤 한 번 통째로 돈다. 그다음 `codex exec review --base dev` 와 적대적 리뷰 에이전트를 돌리고 P1·P2 를 고친 뒤 PR 을 연다. CI 가 PR 에서 같은 검증을 다시 돈다. 병합은 사용자 허락 뒤다.

## 안 하는 것

- 새 오류 코드(405·409·503 범용)를 DocsTest 로 문서화하는 것. web 이 분기하지 않는 코드라 계약에 실을 이유가 없다. 계약 diff 0 이 이번의 확인이다
- `TranscriptAnalysisPublishScheduler` 의 tick 반복 ERROR. 핸들러 밖. 별도 이슈 후보
- `AppResponseWriter` 경로의 401·403 로그. 핸들러를 안 거치고 레벨 문제도 관측되지 않았다
- `AsyncRequestTimeoutException`(SSE 타임아웃) 의 별도 처리. `ErrorResponse` 핸들러가 503 WARN 으로 받는다. 30일 실측에 0건이라 더 가르지 않는다
- 응답 4xx 비율 알람. spec 「실패와 되돌리기」가 받은 위험. 관측 이슈로 따로
