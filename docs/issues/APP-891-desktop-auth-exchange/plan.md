# 데스크톱 인증 교환 구현 순서

- 이슈: [APP-891](https://linear.app/minswon/issue/APP-891)
- spec: docs `docs/app-891/public-oauth-callback:projects/PRO-55-데스크톱-회의-사운드-캡처/spec/APP-891/spec.md` @ `8fba547`
- 프로젝트 브랜치: `pro-55/desktop-audio` ← `dev`
- APP 브랜치: `fix/app-891/public-oauth-callback` ← `pro-55/desktop-audio` (`dda89f74`)
- 병합: APP → PRO squash, PRO → dev rebase PR; 부모와 조율 후 수행
- 검증: `./gradlew spotlessCheck build`

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 기존 약속과 어긋나는가 | AuthCookieWriter·CookieBearerTokenResolver의 쿠키 정책을 그대로 사용하며 새 REST만 추가한다 |
| 실측 | 수치를 확인했는가 | access/refresh TTL은 AuthProperties, Desktop TTL은 신규 Properties로 관리한다 |
| 경계 | 호출자와 테스트를 확인했는가 | OAuth success/failure 및 request repository, integration callback, SecurityConfig, AbstractWebTest 더블을 확인했다 |
| 되돌리기 | 복구 비용 | 새 흐름만 사용 중단하고 기존 session logout·integration disconnect로 폐기한다 |
| 사람에게 물은 것 | 열린 질문 | 부모가 고정 callback/API와 fresh Google 계정 확인을 승인했다 |

## 건드리는 것

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| auth/application, domain, infra | 기존 웹 session 발급 | flow 저장·잠금·PKCE 검증과 공유 session Handler 추가 |
| OAuth success/failure, cookie repository | 웹 callback | Desktop flow context와 고정 앱 복귀 |
| IntegrationController | 브라우저 provider OAuth | Desktop ticket 발급과 callback 결과 연결 |
| SecurityConfig, CookieBearerTokenResolver | 쿠키 인증 | 새 public 진입만 명시적으로 허용 |
| migration·test·DocsTest | 없음 | one-use flow schema와 보안·회귀 계약 검증 |

## 순서

### 1. flow 저장과 인증 교환

- 변경: DB 엔티티·repository·Properties·Handler와 session 발급 재사용, REST 진입 추가
- 검증: `./gradlew test --tests '*Desktop*' --tests '*OAuth2LoginService*'`
- 되돌리기: 앱 사용 전 신규 진입을 제거하면 기존 로그인 경로 유지

### 2. 브라우저 callback과 연결 ticket

- 변경: OAuth context·success/failure 분기, workspace ticket과 provider callback
- 검증: `./gradlew test --tests '*Desktop*' --tests '*OAuth2Authentication*' --tests '*IntegrationController*'`
- 되돌리기: 새 ticket 발급을 중단하고 기존 integration authorize 유지

### 3. 계약과 동시성 검증

- 변경: DocsTest와 replay·권한·동시 exchange 검증
- 검증: `./gradlew clean openapi3`
- 되돌리기: 서버·docs mirror를 같은 흐름에서 조율

## 마지막 관문

`./gradlew spotlessCheck build`를 변경 완료 뒤 실행한다. 부모에게 generated REST 계약·테스트 결과·미검증 운영 경계를 전달한다.

## 안 하는 것

Electron callback 수신·remote web UI는 APP-893에서 처리한다. 부모 조율 전 remote PR·merge·배포를 수행하지 않는다.

## 구현에서 확인한 경계

- OAuth request attributes에 Desktop ticket을 저장하고 저장된 Google state와 callback state가 일치할 때만 읽는다. Spring 제거 이후 같은 요청 attribute로 context를 이어받는다.
- 만료 Cookie는 응답용 객체를 새로 만든다. 요청 cookie를 비우면 기존 웹 success handler의 returnTo가 사라지는 경우를 회귀 테스트로 확인했다.
- provider nonce의 Desktop namespace는 기존 HMAC state에 포함한다. 만료·소비·cleanup으로 flow가 없어도 일반 웹 연결 서비스로 넘어가지 않는다.
- 만료 flow cleanup은 expires_at 인덱스와 최대 500행 batch를 사용한다.
- Scoped suite 79개 통과: 동시 exchange 1회 성공, 오답 미소비, 재사용·만료·계정 불일치 거부, callback row 소실 이후 저장 미호출, 정상 웹 callback·returnTo 보존.

- 독립 리뷰에서 웹+Desktop 동시 시작 시 공용 OAuth 쿠키가 덮이는 경계를 확인했다. Desktop authorization request를 별도 state-bound HttpOnly 쿠키로 분리하고 matching callback만 제거한다. 실제 filter의 remove→success 순서 및 remove→failure의 2차 remove에서도 상대 채널·returnTo가 유지되는 회귀를 추가했다.

- prerelease callback scheme은 소유 도메인 역순 `app.heymoa:/`로 확정했다. Google의 HTTPS 서버 callback과 confidential web client는 유지하고 앱은 서버 broker에 S256 verifier를 증명한다.

## 최종 검증 결과

- `./gradlew clean spotlessCheck build openapi3`: 2,703 tests, failures/errors/skipped 0, 3m27s. Kover·bootJar·OpenAPI normalize 포함.
- MCP 패키지 34개 tests도 실패 0. `/mcp`는 별도 Order(2) bearer 체인이고 새 exact desktop 경로는 Order(3)에만 추가했다.
- 생성 `build/api-spec/openapi3.yml`: 82 paths, 115 schemas, internal 15. 기존 docs mirror 대비 Desktop REST 4개 추가, 삭제 없음.
- 생성물을 전용 docs worktree의 `contracts/specs/openapi3-server.yml`에 그대로 복사했고 SHA256 `dcd546284677b1e9e79dd2890836d418faac6557bc131c15c9fdad9c66865e3a` 일치.
- 최종 spec + contract mirror checkpoint: `docs/app-891/desktop-auth-exchange @ b32f4b1`. 계약 동기화 순서는 `contracts/README.md` origin/main@3f47951을 재확인했다.
- 독립 리뷰 지적 Service 단일 invoke·실제 DB callback·웹/앱 동시 OAuth 분리 반영 완료. 추가 운영 blocker 없음.
- 아직 PRO squash/배포·운영 Google/Electron E2E는 부모 조율 대상으로 남긴다.

### RFC 8252 URI 문법 보정

전체 2,703개 통과 뒤 private callback URI와 그 기대값만 naming authority 없는 `app.heymoa:/auth/callback`·`app.heymoa:/integrations/callback`으로 보정했다. REST/DB/Google callback은 바뀌지 않았다. Desktop/OAuth scoped 51개가 통과했고 연결 callback의 실제 single-slash 직렬화 assertion을 포함한 callback 단위 6개도 통과했다. 추가 `spotlessCheck`가 통과했다. 생성 REST에는 private URI 설명이 없으며 기존 exact mirror는 그대로다. 최종 spec checkpoint는 `e9070f6`이다.

### 최신 dev와 provider nonce 경계 검토

서버 dev `9f2b703` 위에 APP-891을 올린 로컬 후보에서 웹과 Desktop이 동일 provider nonce 쿠키를 공유하는 경계를 발견했다. LINEAR/GITHUB의 웹-first·Desktop-first callback 회귀 네 개를 먼저 실패시킨 뒤 Desktop 쿠키를 별도 채널로 분리했다. 서명을 검증한 state가 채널을 결정하고, 해당 채널 nonce만 검증·삭제하며 다른 채널 쿠키로 대체하지 않는다. Google OAuth authorization cookie 분리는 그대로다. REST 계약은 바뀌지 않는다.

설계 반영은 `docs/app-891/provider-nonce-isolation` @ `81cab3d`, 기존 APP-891 spec의 연결 설계 절이다. 수정 후 관련 callback·OAuth 순서·DB flow 집중 29개가 통과했다. 최종 후보의 전체 `spotlessCheck build` 결과와 실제 provider E2E는 Linear에 기록한다. 로컬 후보는 부모가 PRO 반영과 배포를 조율하기 전까지 원격으로 올리지 않는다.

### 공개 provider callback과 실패 관측 후속 구현

- spec: `docs/app-891/public-oauth-callback` @ `8fba547`, 기존 APP-891 spec 경로를 사용합니다.
- APP 브랜치: `fix/app-891/public-oauth-callback` ← 부모 통합 PRO `dda89f74`. 원격 코드 push와 병합은 부모가 조율합니다.
- 계약: 기존 callback의 공개 의미와 signed state·nonce·code 검증을 유지합니다. DTO와 DB 스키마 변경이 없습니다.
- 재현: 실제 HTTP API 검사에서 broken access 쿠키를 함께 보낸 LINEAR/GITHUB 웹·Desktop callback이 먼저 401이 되는 것을 증명합니다.
- 수정: CookieBearerTokenResolver에서 지원 provider의 정확한 GET callback만 access 쿠키를 무시합니다. 다른 메서드와 알 수 없는 provider·제품 보호 API·MCP의 인증은 유지합니다.
- 실패 관측: IntegrationController의 Desktop preclaim 분기는 알려진 입력 거절을 제외한 예외만 고정 operation/provider/exception class로 WARN 기록합니다. 원문·메시지·stack은 넣지 않습니다.
- 검증: 새 HTTP 회귀와 callback privacy 로그 검사를 먼저 실행하고, `./gradlew spotlessCheck build --max-workers=2`를 전체 실행합니다. 변경은 새로운 API나 field를 만들지 않아 생성 계약 미러는 필요하지 않습니다. 테스트·리뷰 기록은 Linear에 남깁니다.
- 되돌리기: resolver 조건과 preclaim 로그를 함께 revert할 수 있으며 데이터 마이그레이션이 없습니다.
