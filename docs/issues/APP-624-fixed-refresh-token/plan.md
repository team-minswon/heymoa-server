# refresh token 값 고정 — 구현 순서

- 이슈: [APP-624](https://linear.app/minswon/issue/APP-624)
- spec: docs `docs/app-624/fixed-refresh-token:projects/_미분류/APP-624/spec.md`
- APP 브랜치: `feat/app-624/fixed-refresh-token` ← `dev` (33007855, APP-599 병합 후)
- 병합: `dev` 로 squash (`[APP-624] …` 커밋 하나). 프로젝트 브랜치 없음
- 검증: `./gradlew spotlessCheck build`, `codex exec review --base dev`

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 발행한 약속과 어긋나나 | `POST /v1/auth/refresh` 의 응답 봉투·경로·오류 코드는 그대로다. 달라지는 것은 `Set-Cookie` 의 내용뿐 — 유예 안 응답이 refresh 쿠키를 생략하던 것이 항상 같은 값으로 다시 내려간다. web 은 `Set-Cookie` 원문을 그대로 흘리고 같은 값도 건너뛰지 않는다(Codex web 검토, `proxy.ts:127`) |
| 실측 | 근거로 댄 숫자가 실제인가 | 배포 전 세션의 재튕김은 2026-09-14 22:36 KST Loki 한 건(`previousTokenHealUntil=null`). 회전이 준 보호가 「두 번 회전이면 사본이 죽는다」인 것은 `Session.rotate` 의 previous 덮어쓰기에서 코드로 확인 |
| 경계 | 영향받는 호출자·테스트 더블을 다 봤나 | `rotationGrace`·`healWindow` 를 읽는 곳은 `RefreshTokensService` 와 그 단위 테스트뿐. `RefreshTokensResult` 를 만드는 곳은 서비스와 `AuthControllerDocsTest`. `createRefreshTokenCookie` 는 컨트롤러와 `OAuth2AuthenticationSuccessHandler`(로그인 — 기본 Max-Age 유지). `Session.rotate`·`reissueUndelivered`·`acceptsPrevious*` 는 서비스와 테스트 셋에서만 쓴다. 마이그레이션 없음 |
| 되돌리기 | 복구 비용 | 코드 revert. 되돌린 옛 코드는 `heal_until = null` 인 previous 를 거부하므로 이 배포 동안 별칭으로 이어 쓴 세션이 한 번 튕길 수 있다 |
| 사람에게 물은 것 | 열린 질문 | 절대 상한 값 — `absolute-ttl: 90d` 로 시작한다. 지금은 상한이 없으므로 어떤 값이든 지금보다 좁다 |

## 건드리는 것

| 파일 | 지금 | 뒤 |
|---|---|---|
| `auth/domain/Session.kt` | `rotate`·`reissueUndelivered`·`acceptsPreviousToken*` | `extend`. 생성자에 `previousToken`(전환기 별칭, 세션이 사는 동안 유지). previous 3열 매핑은 남긴다 |
| `auth/application/RefreshTokensService.kt` | 회전 / 유예 / 복구창 세 경로 | 현재·직전 어느 값이든 같은 경로: 폐기·만료·절대 상한 검사 → 슬라이딩 → 같은 원문 반환. 별칭은 거두지 않는다(Codex P2 두 번 — 진행 중 요청과 응답 순서 역전) |
| `auth/application/dto/RefreshTokensResult.kt` | `refreshToken: String?` | `refreshToken: String`, `refreshTokenExpiresAt: Instant` |
| `auth/presentation/api/AuthCookieWriter.kt` | refresh 쿠키 Max-Age 고정 ttl | `maxAge` 를 받는 오버로드(기본 파라미터는 mockk 가 mock 위에서 평가해 NPE) |
| `auth/presentation/api/AuthController.kt` | refresh 쿠키를 조건부로 내림 | 항상 같은 값으로, Max-Age = 남은 수명 |
| `common/.../AuthProperties.kt` · `application.yml` | `rotation-grace`·`heal-window` | `absolute-ttl` |
| 테스트 넷 | 회전·유예·복구 검사 | 같은 값 재발급·Max-Age·응답 유실 뒤 재요청·별칭 전환·절대 상한·로그아웃 뒤 거부로 교체 |

## 순서

### 1. 테스트를 먼저 새 동작으로 바꾼다

단위 셋(`RefreshTokensServiceTest`·`SessionTest`·`LogoutServiceTest`)과 API 하나. 컴파일이 깨지는 것이 첫 빨간불이다.

### 2. 도메인·서비스·DTO·설정

`Session` → `AuthProperties`·yml → `RefreshTokensResult` → `RefreshTokensService`.

### 3. 쿠키와 컨트롤러

`AuthCookieWriter.createRefreshTokenCookie(maxAge)` → `AuthController` 가 항상 같은 값을 남은 수명으로.

## 마지막 관문

- `./gradlew spotlessCheck build` 초록
- `codex exec review --base dev` P1·P2 없음
- 배포 뒤 7일 Loki: `복구 기한을 넘긴`·`유예를 넘긴` 0, `INVALID_REFRESH_TOKEN` 은 로그아웃·만료·상한만

## 안 하는 것

- previous 3열·인덱스 삭제와 락의 조건부 UPDATE 전환 — 2차
- web — 변경 0
- 재사용 감지·family 폐기 — 회전이 없으면 성립하지 않는다
