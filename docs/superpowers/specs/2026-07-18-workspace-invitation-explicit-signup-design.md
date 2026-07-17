# 워크스페이스 초대와 명시적 신규 가입 도메인 설계

## 목표

워크스페이스 초대의 상태와 보안 토큰을 표현하는 영속 도메인을 구축하고, Google OAuth 인증 성공과 Heymoa 회원가입 확정을 분리한다. 신규 사용자는 Google 인증만으로 자동 가입되지 않으며, 10분 동안 한 번만 사용할 수 있는 SignupTicket을 명시적으로 확정해야 User와 Account가 생성된다.

초대받은 신규 사용자는 가입 후 자동으로 초대를 수락하지 않는다. 개인 기본 워크스페이스와 OWNER 멤버십을 가진 정상 계정을 먼저 생성하고 로그인한 뒤, 원래 Invitation ID가 연결된 초대 화면으로 복귀해 별도로 수락한다.

## 선행 조건

이 설계는 `2026-07-17-workspace-owner-role-design.md`를 전제로 한다.

- 역할은 `OWNER`, `ADMIN`, `MEMBER`다.
- Workspace 생성자는 OWNER다.
- 사용자는 소속 또는 기본 Workspace 없이 존재할 수 있다.
- OWNER는 ADMIN 또는 MEMBER를 초대할 수 있다.
- ADMIN은 MEMBER만 초대할 수 있다.
- 초대로 OWNER를 지정할 수 없고 소유권 이전만 사용한다.

## 현재 상태

- `OAuth2LoginService`는 처음 보는 Google Account이면 즉시 User, Account, 개인 Workspace, OWNER WorkspaceMember, Session을 생성한다.
- OAuth 성공 Handler는 신규·기존 사용자를 구분하지 않고 액세스·리프레시 쿠키를 발급한다.
- OAuth 임시 `returnTo`는 HttpOnly 쿠키에 최대 3분 보존되고 상대 경로만 허용한다.
- WorkspaceInvitation, SignupTicket, Notification, Outbox, AuditLog 도메인은 아직 없다.
- 초대 생성·조회·수락·거절·취소·재발송 API도 아직 없다.

## 범위

- WorkspaceInvitation 엔티티, 상태, 저장소
- 초대 이메일 정규화
- 초대 토큰 생성, digest 저장, 버전 회전
- 7일 만료와 활성 PENDING 중복 방지
- Invitation 상태 전이의 도메인 기반
- SignupTicket 엔티티와 저장소
- SignupTicket HttpOnly 쿠키
- 10분 만료, 일회성 소비, 재인증 시 티켓 회전
- Google `email_verified` 검증
- 기존 사용자 로그인과 신규 사용자 가입 대기 분리
- 가입 정보 조회 API
- 명시적 가입 확정 API
- 가입 확정 시 User, Account, 개인 Workspace, OWNER WorkspaceMember, Session의 원자적 생성
- 가입 후 nullable Invitation ID 연결
- Flyway, 단위, 통합, 동시성, E2E, REST Docs 테스트

## 제외 범위

- 초대 생성·목록·상세·공개 Preview HTTP API
- 초대 수락·거절·취소·재발송 HTTP API
- 초대 수락 시 WorkspaceMember 생성
- 이메일 Outbox, Delivery, Worker, 공급자 연동
- Notification과 AuditLog
- 초대·Preview rate limit
- 만료·종료 데이터 정리 Worker와 운영 지표
- 멤버 관리, 역할 변경, 제거, 탈퇴, 소유권 이전
- 프로필 이미지 업로드·변경
- 다른 OAuth 공급자 연결과 다중 Account 연결
- 프론트엔드 가입·초대 화면

후속 이슈는 이 설계의 Invitation 상태 전이와 SignupTicket 결과를 사용한다. 이메일 발송은 Outbox 이슈, Notification·AuditLog는 영속 기반 이슈, 초대 관리와 응답 API는 API 이슈에서 구현한다.

## 확정된 제품 규칙

### 신규 가입과 초대

- Google OAuth 성공만으로 User와 Account를 만들지 않는다.
- 신규 사용자는 가입 확인 화면에서 이름을 수정할 수 있다.
- 이메일은 검증된 Google 값을 사용하며 수정할 수 없다.
- 프로필 이미지는 Google 값을 그대로 사용한다.
- 가입 확정 시 개인 기본 Workspace와 OWNER 멤버십을 생성한다.
- 가입 확정 후 Session과 인증 쿠키를 발급한다.
- 유효한 초대가 연결돼도 가입과 동시에 수락하지 않는다.
- 가입 후 Invitation ID가 연결된 인증된 초대 화면으로 복귀한다.
- 초대가 가입 도중 만료돼도 회원가입 자체는 정상 완료한다.
- 초대받지 않은 신규 사용자도 같은 가입 흐름으로 정상 가입할 수 있다.
- 기존 Account가 있는 사용자는 가입 확인 없이 로그인하고 원래 화면으로 복귀한다.

### 이메일과 계정 경계

- Google OAuth 응답은 `email_verified=true`여야 한다.
- 비교용 이메일은 앞뒤 공백을 제거하고 `Locale.ROOT` 기준 소문자로 변환한다.
- 처음 보는 provider account ID인데 같은 이메일의 User가 있으면 자동 연결하지 않고 `EMAIL_ALREADY_REGISTERED`로 중단한다.
- 여러 로그인 수단을 연결하는 기능은 기존 계정으로 먼저 인증한 별도 유스케이스로 구현한다.
- Invitation은 가입 여부와 관계없이 정규화 이메일만 초대 대상의 원천으로 사용한다.
- 초대 수락 시 로그인 User 이메일과 Invitation 이메일이 일치해야 한다.

### 초대 생성과 재발송 기반

- 같은 Workspace와 이메일에 아직 유효한 PENDING Invitation이 있으면 새 생성을 거부한다.
- 중복 생성은 `DUPLICATE_ACTIVE_INVITATION`으로 표현하고 별도 재발송을 사용한다.
- 이미 WorkspaceMember인 이메일은 `ALREADY_WORKSPACE_MEMBER`로 초대 생성을 거부한다.
- 초대 API로 기존 멤버의 역할을 바꾸지 않는다.
- 재발송은 기존 Invitation 행의 토큰을 회전한다.
- 재발송할 때 이전 링크를 즉시 폐기하고 만료 시각을 재발송 시점부터 7일로 갱신한다.
- 재발송 rate limit과 실제 이메일 발송은 후속 이슈에서 구현한다.

## 검토한 아키텍처

### 선택: 영속 Invitation과 영속 SignupTicket

Invitation과 SignupTicket을 각각 독립적인 영속 도메인으로 둔다. 브라우저가 제시하는 원문 토큰은 DB에 저장하지 않고 HMAC digest만 저장한다. 가입 확정은 SignupTicket 행을 잠근 뒤 가입 데이터와 티켓 소비를 하나의 트랜잭션으로 처리한다.

이 방식은 서버 재시작 후에도 가입 대기 상태를 복구하고, 일회성 소비와 동시 요청을 PostgreSQL 잠금과 Unique Constraint로 보장할 수 있다. 향후 Outbox, Notification, AuditLog, 초대 API는 Invitation ID를 참조해 추가할 수 있다.

### 제외: 서명된 Signup JWT와 사용 기록

가입 정보를 짧은 만료 JWT에 넣더라도 일회성 소비를 보장하려면 사용된 `jti` 저장소가 필요하다. JWT와 사용 기록이라는 두 상태, 서명키 회전, 토큰 claim 버전 관리가 추가되므로 영속 SignupTicket보다 단순하지 않다.

### 제외: 가입 대기 User와 Account

OAuth 성공 시 PENDING User와 Account를 먼저 만들면 명시적 가입 전에 사용자 데이터가 생성된다. 미완료 사용자 정리와 모든 인증·조회에서 PENDING 제외 규칙이 필요하며, 이 이슈의 완료 조건에도 맞지 않는다.

## 패키지와 컴포넌트 경계

Invitation은 향후 API, 이메일, 알림, 감사 로그가 확장되는 독립 기능이므로 `com.heymoa.invitation` 최상위 기능 패키지에 둔다.

```text
invitation
├─ domain: WorkspaceInvitation, WorkspaceInvitationStatus
├─ application: Repository port, 토큰·상태 Handler
└─ infra: JPA Repository 구현, 토큰 digest 구현

auth
├─ domain: SignupTicket
├─ application: OAuth 로그인, 가입 context, 가입 확정 Service
├─ application Handler: 가입 프로비저닝, SignupTicket 조율
├─ infra: SignupTicket JPA Repository
└─ presentation: 가입 Controller, SignupTicket 쿠키 처리
```

단일 기능 Service와 `Service -> Handler -> Repository/Infra` 흐름을 지킨다. Service가 다른 Service를 호출하지 않는다. 기존 `ProvisionGoogleUserHandler`는 가입 확정 트랜잭션에서 User, 개인 Workspace, OWNER WorkspaceMember 구성을 담당한다.

## WorkspaceInvitation 데이터 모델

### 필드

- `id`: 13자리 TSID
- `workspaceId`: 13자리 TSID
- `inviterUserId`: 13자리 TSID
- `inviteeEmail`: 정규화 이메일
- `role`: ADMIN 또는 MEMBER
- `status`: PENDING, ACCEPTED, REJECTED, CANCELED, EXPIRED
- `tokenDigest`: HMAC-SHA-256 결과
- `tokenVersion`: 최초 1
- `expiresAt`: 최초 생성 또는 재발송 시점부터 7일
- `resolvedAt`: 종료 상태로 전이된 시각, PENDING이면 null
- `createdAt`, `updatedAt`

### DB 제약

- Primary Key는 `VARCHAR(13)` TSID다.
- Workspace와 inviter User 외래 키를 둔다.
- `tokenDigest`는 전역 Unique다.
- `(workspace_id, invitee_email)`은 `status = 'PENDING'`에만 적용되는 부분 Unique Index를 둔다.
- `tokenVersion >= 1` Check Constraint를 둔다.
- Invitation role은 ADMIN, MEMBER만 허용한다.
- Invitation status는 정의된 다섯 상태만 허용한다.

부분 Unique Index는 동시에 같은 활성 초대를 생성하는 경쟁 상태의 마지막 방어선이다. 만료된 PENDING 행은 명령 처리 시 잠금 안에서 먼저 EXPIRED로 전환한 뒤 새 Invitation을 생성한다.

### 상태 전이

```text
PENDING -> ACCEPTED
PENDING -> REJECTED
PENDING -> CANCELED
PENDING -> EXPIRED
PENDING -> PENDING: 재발송에 의한 토큰 회전
```

- 수락·거절·취소는 PENDING이고 만료 전일 때만 가능하다.
- `expiresAt`을 지난 PENDING은 다른 명령 전에 EXPIRED로 전환한다.
- 종료 상태에서는 수락·거절·취소·재발송을 허용하지 않는다.
- 재발송은 새 digest로 교체하고 tokenVersion을 증가시키며 expiresAt을 현재부터 7일로 변경한다.
- 이번 이슈의 상태 메서드는 DB 상태 불변식만 담당한다. WorkspaceMember 생성과 HTTP 오류 변환은 후속 API 이슈에서 처리한다.

## SignupTicket 데이터 모델

### 필드

- `id`: 13자리 TSID
- `provider`
- `providerAccountId`
- `email`: 검증·정규화된 Google 이메일
- `name`: Google 이름
- `image`: nullable Google 프로필 이미지
- `invitationId`: nullable 13자리 TSID
- `tokenDigest`: HMAC-SHA-256 결과
- `tokenVersion`: 최초 1
- `expiresAt`: 발급 시점부터 10분
- `consumedAt`: 가입 완료 전에는 null
- `createdAt`, `updatedAt`

### 제약과 회전

- `tokenDigest`는 Unique다.
- `(provider, provider_account_id)`는 Unique다.
- `invitationId`는 nullable Invitation 외래 키다.
- `tokenVersion >= 1` Check Constraint를 둔다.
- 같은 Google 사용자가 가입 전에 OAuth를 다시 완료하면 새 행을 만들지 않는다.
- 기존 티켓 행을 잠근 뒤 digest, Google profile, nullable Invitation ID, expiresAt을 갱신하고 tokenVersion을 증가시킨다.
- 이전 SignupTicket 쿠키는 새 digest와 일치하지 않아 즉시 무효가 된다.
- 가입 확정 시 digest로 비관적 잠금 조회하고 만료·소비 여부를 검사한다.
- 가입 데이터와 같은 트랜잭션에서 consumedAt을 기록한다.
- 중간 실패가 발생하면 consumedAt도 롤백되어 사용자가 다시 시도할 수 있다.

SignupTicket은 별도 상태 enum을 두지 않는다. `consumedAt`과 `expiresAt`이 일회성·만료 상태의 원천이다.

## 토큰 보안

Invitation과 SignupTicket 원문은 각각 256비트 이상의 CSPRNG 값으로 생성하고 Base64 URL-safe 문자열로 인코딩한다.

- Invitation 원문은 이메일의 공개 Preview 링크에서 사용한다.
- SignupTicket 원문은 HttpOnly 쿠키에서만 사용한다.
- DB에는 원문 대신 HMAC-SHA-256 digest만 저장한다.
- Invitation과 SignupTicket은 서로 다른 HMAC 비밀키를 사용한다.
- 원문과 digest는 DTO, 예외 메시지, 애플리케이션 로그에 포함하지 않는다.
- 재발송이나 재인증 시 원문을 복원하지 않고 새 원문과 digest를 생성한다.

공개 Preview는 로그인 전 링크 소유를 증명하기 위해 원문 Invitation token을 받는다. 서버는 동일한 digest를 계산해 Invitation을 조회한다. Preview는 Workspace 이름, 역할, 만료일, 마스킹 이메일, 상태만 노출하고 수락 권한을 부여하지 않는다. 실제 수락은 인증된 User 이메일 일치를 추가로 검사한다.

## Invitation 문맥과 returnTo

원문 Invitation token은 공개 Preview에서만 사용한다. Preview API는 토큰 검증 후 외부 식별자인 Invitation ID를 반환한다. 프론트는 OAuth 시작 시 원문 token이 아니라 다음 상대 경로를 returnTo로 전달한다.

```text
/invitations/{13자리 invitationId}
```

- 현재 외부 URL과 `//`, 역슬래시, null 문자를 거부하는 상대 경로 검증은 유지한다.
- 정확한 Invitation 경로 형식만 Invitation 문맥으로 인식한다.
- SignupTicket에는 returnTo 문자열이나 원문 token 대신 Invitation ID만 저장한다.
- 일반 OAuth 로그인 returnTo 정책은 유지한다.
- 가입 완료 응답은 nullable Invitation ID를 반환한다.
- 후속 인증된 수락·거절 API는 Invitation ID와 로그인 이메일로 권한을 검사한다.

## OAuth 로그인 분리

OAuth2LoginService 결과를 다음 두 종류로 분리한다.

### Authenticated

- access token
- refresh token
- 검증된 returnTo

기존 Account를 찾으면 User를 조회하고 Session을 생성한 뒤 Authenticated를 반환한다. SignupTicket은 만들지 않는다.

### SignupRequired

- SignupTicket 원문
- 고정된 가입 확인 경로

처음 보는 Account이면 다음 순서로 처리한다.

1. Google `email_verified=true`를 확인한다.
2. 이메일을 정규화한다.
3. 같은 이메일 User가 있는지 확인한다.
4. 존재하면 자동 Account 연결 없이 `EMAIL_ALREADY_REGISTERED`로 중단한다.
5. returnTo에서 유효한 Invitation ID 문맥을 추출한다.
6. SignupTicket을 생성하거나 기존 티켓을 잠근 뒤 회전한다.
7. User, Account, Workspace, WorkspaceMember, Session은 생성하지 않는다.
8. SignupRequired를 반환한다.

OAuth 성공 Handler는 Authenticated일 때만 액세스·리프레시 쿠키를 설정한다. SignupRequired일 때는 SignupTicket 쿠키만 설정하고 웹의 `/signup/confirm`으로 이동한다. 두 경우 모두 OAuth 임시 authorization request와 returnTo 쿠키를 제거한다.

## 가입 API

### GET /v1/auth/signup/context

SignupTicket 쿠키를 검증하고 다음 정보를 반환한다.

- email
- name
- nullable image
- expiresAt
- nullable invitationId

원문 SignupTicket과 digest는 응답하지 않는다. 응답에는 `Cache-Control: no-store`를 사용한다.

### POST /v1/auth/signup/confirm

요청에는 사용자가 수정 가능한 `name`만 받는다. 이메일, image, provider, providerAccountId, Invitation ID는 요청 DTO에 넣지 않고 SignupTicket의 값을 사용한다.

처리 순서는 다음과 같다.

1. 허용된 프론트 Origin인지 검증한다.
2. SignupTicket digest로 행을 비관적 잠금 조회한다.
3. 만료·소비 여부를 검증한다.
4. Account와 이메일 중복을 트랜잭션 안에서 다시 확인한다.
5. 개인 기본 Workspace를 생성한다.
6. User를 생성한다.
7. User의 OWNER WorkspaceMember를 생성한다.
8. Google Account를 생성한다.
9. Session을 생성한다.
10. SignupTicket consumedAt을 기록한다.
11. 전체 트랜잭션을 커밋한다.
12. presentation 계층에서 액세스·리프레시 쿠키를 설정한다.
13. SignupTicket 쿠키를 만료시킨다.
14. userId, defaultWorkspaceId, nullable invitationId를 반환한다.

Invitation이 가입 도중 만료돼도 가입 트랜잭션은 성공한다. 후속 초대 화면이 Invitation 상태를 조회해 만료를 표시한다. 이메일이 다른 계정으로 가입한 경우에도 회원가입 자체는 허용하지만, 후속 수락 API가 이메일 불일치로 거부하고 계정 전환을 안내한다.

## 트랜잭션과 동시성

- SignupTicket 조회부터 가입 데이터 생성과 consumedAt 기록까지 하나의 트랜잭션으로 처리한다.
- 같은 티켓의 동시 confirm은 SignupTicket 비관적 잠금으로 직렬화한다.
- 첫 요청만 가입을 완료하고 두 번째 요청은 소비 완료 상태를 확인한다.
- User, Account Unique Constraint는 별도 티켓이나 데이터 경쟁 상태의 최종 방어선이다.
- WorkspaceMember 또는 Session 저장이 실패하면 User, Account, Workspace, OWNER 멤버십, SignupTicket 소비를 모두 롤백한다.
- 응답 쿠키는 Service 트랜잭션이 성공한 뒤 presentation 계층에서 설정한다.
- Invitation 생성 시 활성 Invitation을 잠금 조회하고 만료를 반영한 뒤 생성한다.
- 동시에 활성 Invitation 두 개가 삽입되면 부분 Unique Index가 중복을 차단한다.

## 쿠키와 요청 보안

SignupTicket 쿠키 설정은 인증 쿠키와 분리한다.

- name: `signup_ticket`
- HttpOnly: true
- Secure: 운영 환경 true
- SameSite: Lax
- Domain: 미설정
- Path: `/v1/auth/signup`
- Max-Age: 10분

OAuth 임시 authorization request와 returnTo 쿠키에도 SameSite=Lax를 명시한다. 운영 환경에서는 HTTPS가 아니면 SignupTicket을 발급하지 않는다.

현재 애플리케이션의 CSRF가 비활성화되어 있으므로 가입 확정은 다음을 모두 요구한다.

- POST
- JSON Content-Type
- 설정된 프론트 Origin과 Origin 헤더의 정확한 일치
- SameSite=Lax 쿠키
- credentials를 허용하는 기존 CORS 정책

SignupTicket은 가입 context와 가입 확정 이외의 API에서 사용자 인증으로 인정하지 않는다.

## 오류 계약

- SignupTicket 쿠키 없음: `401 SIGNUP_TICKET_REQUIRED`
- digest와 일치하는 티켓 없음 또는 변조: `401 INVALID_SIGNUP_TICKET`
- 티켓 10분 만료: `410 SIGNUP_TICKET_EXPIRED`
- 이미 소비된 티켓: `409 SIGNUP_TICKET_ALREADY_CONSUMED`
- Google 이메일 미검증: OAuth 실패 redirect의 `GOOGLE_EMAIL_NOT_VERIFIED`
- 동일 이메일 User 존재: OAuth 실패 redirect의 `EMAIL_ALREADY_REGISTERED`
- 이름 공백·길이 위반: `400 BAD_REQUEST`
- 허용되지 않은 Origin: `403 FORBIDDEN`
- 가입 중 User 또는 Account 경쟁 충돌: `409 SIGNUP_CONFLICT`
- 가입 저장 실패: 일반 500, 전체 트랜잭션 롤백

만료·변조·소비 완료처럼 재사용할 수 없는 티켓은 오류 응답과 함께 SignupTicket 쿠키를 삭제한다. 이름 검증이나 일시적인 저장 실패처럼 재시도 가능한 오류는 쿠키를 유지한다. 내부 Constraint 이름, Google sub, 전체 이메일, 토큰 원문과 digest를 오류 응답이나 로그에 노출하지 않는다.

## 테스트 설계

모든 테스트 이름은 한글로 작성한다. 단위 테스트는 Kotest DescribeSpec과 MockK, 통합·E2E 테스트는 JUnit 5와 AssertJ를 사용한다. 시간은 주입된 Clock으로 고정한다.

### 도메인 단위 테스트

WorkspaceInvitation:

- 이메일 정규화
- OWNER 초대 역할 거부
- 최초 PENDING과 7일 만료
- 허용된 상태 전이
- 종료 상태의 추가 전이 거부
- 만료 전 EXPIRED 전환 거부
- 재발송 digest·버전·만료 갱신
- 종료 상태 재발송 거부

SignupTicket:

- 최초 10분 만료
- 유효·만료·소비 판정
- 소비 티켓 재사용 거부
- 재인증 시 digest·버전·프로필·Invitation ID 갱신
- 이전 digest 무효화

### Service 단위 테스트

OAuth2LoginService:

- 기존 Account는 SignupTicket 없이 Session 생성
- 신규 Account는 SignupTicket만 생성
- 신규 OAuth 성공 직후 가입 데이터가 생성되지 않음
- 미검증 Google 이메일 거부
- 새로운 provider sub와 기존 이메일 충돌 거부
- 올바른 Invitation returnTo 연결
- 잘못된 Invitation 경로 무시

GetSignupContextService:

- 유효한 Google 정보와 nullable Invitation ID 반환
- 티켓 없음·변조·만료·소비 오류
- 원문과 digest 미노출

ConfirmSignupService:

- 수정된 이름과 티켓의 이메일·이미지 사용
- 개인 Workspace와 OWNER 멤버십 생성
- Account·Session 생성과 티켓 소비
- nullable Invitation ID 유지
- 이름 검증 실패 시 저장 없음

### PostgreSQL 통합·동시성 테스트

- 같은 Workspace·이메일 PENDING Invitation 중복 거부
- 종료 상태 이후 새 Invitation 허용
- 서로 다른 Workspace의 같은 이메일 초대 허용
- Invitation tokenDigest 중복 거부
- SignupTicket provider·providerAccountId 중복 거부
- SignupTicket 비관적 잠금
- WorkspaceMember 또는 Session 실패 시 전체 가입 롤백
- 같은 SignupTicket 동시 confirm에서 한 요청만 성공
- 동시 요청 뒤 User, Account, Workspace, OWNER 멤버십, Session이 각각 하나만 존재

### HTTP E2E와 REST Docs

- 기존 사용자 OAuth 성공 시 인증 쿠키 발급
- 신규 사용자 OAuth 성공 시 SignupTicket 쿠키만 발급
- OAuth 성공 직후 신규 가입 데이터 미생성
- 가입 context 조회
- 가입 확정 후 인증 쿠키 발급과 SignupTicket 쿠키 삭제
- 초대 없는 가입의 null Invitation ID
- 초대 연결 가입의 Invitation ID
- 가입 도중 Invitation 만료와 회원가입 성공
- 티켓 없음·변조·만료·재사용 오류
- 잘못된 Origin 거부
- 기존 refresh·logout 회귀

가입 Controller 문서화 테스트는 `AuthSignupControllerDocsTest`로 작성한다. 성공, 요청 검증 400, 인증 자격증명 401, Origin 403, 만료 410, 소비·충돌 409를 문서화한다. Spring REST Docs와 restdocs-api-spec으로 OpenAPI를 생성하고 수동 YAML이나 springdoc 어노테이션은 추가하지 않는다.

### Flyway 스키마 검증

- Invitation 역할·상태 Check Constraint
- PENDING 부분 Unique Index
- Invitation과 SignupTicket digest Unique
- provider·providerAccountId Unique
- 외래 키와 nullable 규칙
- 공개 식별자 `VARCHAR(13)` TSID

## 완료 기준

- Google OAuth 성공만으로 신규 User, Account, Workspace, WorkspaceMember, Session이 생성되지 않는다.
- 사용자가 가입을 확정해야 가입 데이터와 Session이 원자적으로 생성된다.
- 신규 사용자의 개인 Workspace 멤버십은 OWNER다.
- 기존 가입자는 기존 로그인 흐름을 유지한다.
- SignupTicket은 10분 동안 한 번만 사용할 수 있고 동시 confirm에 안전하다.
- 가입 중 실패하면 부분 데이터와 티켓 소비가 남지 않는다.
- Invitation은 상태, 7일 만료, 활성 중복, 토큰 회전 불변식을 지킨다.
- Invitation과 SignupTicket 원문은 DB와 API 응답에 저장·노출되지 않는다.
- 초대받은 신규 사용자는 가입 후 자동 수락되지 않고 Invitation ID가 연결된 흐름으로 복귀한다.
- 이메일이 다른 로그인 계정은 후속 수락 API에서 거부된다.
- 기존 인증 회귀 테스트, 전체 테스트, 포맷 검사, OpenAPI 생성이 통과한다.

## 후속 이슈 연결

- Transactional Outbox 이슈는 Invitation ID를 참조해 이메일 발송 이벤트와 Delivery를 생성한다.
- Notification·AuditLog 이슈는 정규화 이메일로 기존 User를 조회하고 Invitation ID를 기록한다.
- 초대 API 이슈는 이 도메인 상태 전이와 Repository를 사용해 생성·조회·Preview·수락·거절·취소·재발송을 구현한다.
- 수락 API는 Invitation ID, 로그인 이메일, 잠금, WorkspaceMember Unique Constraint로 중복 수락을 방지한다.
- 운영 이슈는 원문 토큰 로그 마스킹, Preview rate limit, 만료 반영 Worker와 데이터 정리를 추가한다.
- 프론트 이슈는 signup context·confirm 계약과 nullable Invitation ID를 사용한다.
