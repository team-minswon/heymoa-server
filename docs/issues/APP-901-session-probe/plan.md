# 세션 읽기 API와 refresh 실패 사유 구현 순서

- 이슈: [APP-901](https://linear.app/minswon/issue/APP-901)
- spec: docs `docs/app-901/session-probe:projects/_미분류/APP-901/spec.md` @ `31e2fb99054f335228e5ce9d943a286849fe2656` (설계 본문은 최초 검토 `3c992cb`와 동일하고 생성 계약만 추가됐습니다.)
- 프로젝트 브랜치: 없음
- APP 브랜치: `feat/app-901/session-probe` ← 검증한 최신 dev 통합 후보 `df77193e776985337279634f02d3c97620bb26ec`
- 병합: docs main 반영과 검증 뒤 부모 작업자가 최신 dev에 통합합니다. 구현 중 remote push와 배포는 보류합니다.
- 검증: `./gradlew spotlessCheck build`

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 발행 계약과 어긋나나 | AuthController는 refresh/logout만 제공합니다. 별도 GET은 기존 응답을 바꾸지 않으며 CurrentUserInfoResponse 필드를 재사용합니다. |
| 실측 | 숫자가 실제 측정인가 | 최근 refresh 401 로그는 실패 유형만 확인했습니다. 원인별 빈도와 성능 수치를 주장하지 않습니다. |
| 경계 | 호출자와 테스트 더블을 확인했나 | CookieBearerTokenResolver와 SecurityConfig의 정확한 GET 예외, 공유 AbstractWebTest 서비스 더블, OperationNormalizer의 public operation 등록이 필요합니다. MCP 별도 체인은 수정하지 않습니다. |
| 되돌리기 | 복구 비용은 얼마인가 | DB 변경이 없습니다. APP-902 소비자를 먼저 되돌린 뒤 API를 제거할 수 있습니다. |
| 사람에게 물은 것 | 결정이 남았나 | 부모와 설계 작성자가 BadJwtException만 입력 오류 처리, 삭제 계정 anonymous, 내부 enum 사유만 로그에 기록하기로 확정했습니다. 운영 통계는 배포 후 측정합니다. |

## 건드리는 것

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| `auth/application/GetAuthSessionService.kt`, `dto/AuthSessionResult.kt` | 신규 | 기존 JwtDecoder와 UserDao를 사용한 읽기 유스케이스와 사용자 존재를 보장하는 결과 |
| `auth/presentation/api/AuthController.kt`, `dto/AuthSessionResponse.kt` | refresh/logout API | GET 탐침과 nullable user 생략 응답, no-store |
| `common/presentation/api/security/{CookieBearerTokenResolver,SecurityConfig}.kt` | 보호 요청 access 검증 | 정확한 GET 탐침에만 permitAll과 resolver 우회 |
| `auth/application/RefreshTokensService.kt`, `exception/InvalidRefreshTokenException.kt` | 메시지로만 실패 구분 | 기존 401을 유지하며 고정 내부 사유를 전달하고 실패 메시지의 식별자 제거 |
| `common/presentation/api/GlobalExceptionHandler.kt` | 업무 예외 INFO | refresh 거절에는 안전한 사유 enum을 추가 |
| 관련 서비스·HTTP·DocsTest와 docs 지원 코드 | 기존 인증 검증 | 입력/장애 구분, cookie와 DB 무변경, 메서드 범위, 계약과 로그 안전성 검증 |

## 순서

### 1. 세션 읽기 API

- 바꾸는 것: application 결과와 단일 invoke 서비스, presentation 응답, 정확한 GET security 설정과 no-store를 추가합니다.
- 검증: `./gradlew test --tests '*GetAuthSessionServiceTest' --tests '*AuthSessionApiTest' --tests '*CookieBearerTokenResolverTest' --max-workers=2`
- 되돌리기: 새 endpoint와 그 security 예외를 함께 revert합니다. 데이터 변경은 없습니다.

### 2. refresh 실패 관측과 계약

- 바꾸는 것: 예외 reason을 호환 기본값으로 추가하고 거절 로그에 고정 enum만 남깁니다. 해당 서비스 테스트의 시계를 고정하고 만료 경계를 검증합니다. 공유 docs context와 public operation을 등록하고 응답 분기를 문서화합니다.
- 검증: `./gradlew test --tests '*RefreshTokensServiceTest' --tests '*GlobalExceptionHandlerLevelTest' --tests '*AuthControllerDocsTest' --tests '*OpenApi3NormalizerOperationSecurityTest' --max-workers=2`
- 되돌리기: reason과 로그 변경만 revert할 수 있으며 기존 오류 코드에는 영향이 없습니다.

## 마지막 관문

`./gradlew clean openapi3`로 삭제된 snippet 없이 REST 계약을 생성합니다. `./gradlew spotlessCheck build`를 전체 실행하고 독립 코드 리뷰를 받습니다. 생성물 `build/api-spec/openapi3.yml`을 docs owner 계약에 미러하고 APP-902 작성자에게 전달합니다. CI 테스트는 저장소 변수에 따라 생략되므로 로컬 전체 검증 결과를 남깁니다. 같은 worktree의 Gradle은 순차 실행합니다.

## 안 하는 것

refresh 회전, GET 토큰 갱신, marker cookie, 세션 DB 조회/수명 변경, MCP 인증 및 배포는 변경하지 않습니다. 웹 소비자는 APP-902가 담당합니다.
