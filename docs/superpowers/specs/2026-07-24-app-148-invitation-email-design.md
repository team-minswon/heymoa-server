# APP-148 — 멤버 초대 이메일 발송 및 미가입자 초대 확대 설계

날짜: 2026-07-24 · 이슈: [APP-148](https://linear.app/minswon/issue/APP-148)

- 대상 저장소: `heymoa-server`(백엔드), `heymoa-web`(프론트엔드) — **이번에는 웹도 이 작업 범위에 포함**
- 기반: APP-63 워크스페이스 초대 + 인앱 알림 MVP (`2026-07-21-app-63-workspace-invitation-notification-design.md`)
- 상태: 승인됨 (구현 전)

## 1. 목표와 범위

초대 이메일을 AWS SES로 발송하고, 미가입자도 이메일 링크로 초대받아 가입 후 합류할 수 있게 한다.

**포함**: 초대 생성 시 이메일 발송(가입자·미가입자), 미가입자 초대 저장, 이메일 링크 토큰 수락 API, 초대 1일 만료(EXPIRED), 웹 `/invite` 랜딩 페이지, 기존 멤버 탭·알림 벨 반영.

**제외(보류)**: 발송 실패 재시도 큐(관리자 재초대가 복구 경로), 초대 재발송 버튼(만료 후 재초대로 갈음), 만료 스케줄러(lazy 판정으로 충분), 이메일 수신 거부 관리, 일괄 초대.

## 2. 확정된 제품 규칙

- **링크 클릭 = 자동 수락.** 이메일 링크는 수락 의사로 간주한다. 거절은 기존 인앱 알림에서만 가능하고, 이메일을 무시하면 1일 후 만료된다.
- **이메일 일치 강제.** 로그인 계정 이메일이 초대 이메일과 다르면 수락 불가(403). 관리자는 상대가 실제 쓰는 이메일로 초대한다는 전제.
- **만료 1일.** 생성 시각 + 24시간. 만료된 초대는 수락·거절·취소 시도 시점에 EXPIRED로 전이(lazy). 만료 후 관리자가 재초대하면 새 토큰이 발송된다.
- **가입자 초대는 인앱 알림 + 이메일 병행.** 미가입자는 이메일만(알림 받을 유저가 없음).
- 초대 생성 권한(ADMIN만), 취소 권한, PENDING 1건 규칙 등 APP-63의 기존 규칙은 전부 유지된다. 단 중복 판정 기준이 user에서 **email**로 바뀐다.
- `InviteeNotFound`(404)는 폐기 — 미가입자 초대가 정상 경로가 된다.

## 3. 데이터 모델

`workspace_invitations` 확장 (마이그레이션 번호는 구현 시점에 dev 선점 확인 — 현재 기준 V20):

| 변경 | 내용 |
|---|---|
| `invitee_user_id` | NOT NULL → nullable. 미가입자 초대는 null, 토큰 수락 시점에 채움 |
| `invitee_email` 추가 | `VARCHAR(255) NOT NULL`. 앱 계층에서 trim + 소문자 정규화 후 저장. 기존 행은 users 조인으로 백필 |
| `token_digest` 추가 | `VARCHAR(64) NOT NULL` + 유니크 인덱스. 토큰 SHA-256 hex. 기존 행은 매칭 불가능한 랜덤 값으로 백필 |
| `expires_at` 추가 | `TIMESTAMPTZ NOT NULL`. 생성 + 1일. 기존 행은 백필 시점 + 1일 |
| status CHECK | `EXPIRED` 추가 |
| 부분 유니크 인덱스 | `(workspace_id, invitee_user_id) WHERE status='PENDING'` 삭제 → `(workspace_id, invitee_email) WHERE status='PENDING'` 생성 |

**도메인 (`WorkspaceInvitation`)**: `inviteeEmail`·`tokenDigest`·`expiresAt` 추가, `inviteeUserId` nullable. 상태머신에 `PENDING → EXPIRED` 전이 추가(기존 단일 `transitionTo` 게이트 재사용, EXPIRED도 종결 상태). `isExpired(now)` 판정 메서드. 토큰 수락 시 미가입자 초대에 유저를 연결하는 `assignInvitee(userId)`는 PENDING에서만 허용.

**토큰**: `SecureRandom` 32바이트 → base64url. 원본은 이메일 링크에만 실리고 DB·로그에 남기지 않는다. 저장·조회는 SHA-256 digest로만.

**계약 영향**: `WorkspaceInvitationStatus`에 EXPIRED 추가 → `ExposedEnumContractTest` 갱신(의도된 계약 변경), 웹 상태 라벨 추가.

## 4. 초대 생성 흐름

```
requireAdmin → 이메일 정규화 → findByEmail
├─ 가입자   → 이미 멤버 검사(409) → 초대 저장(user_id 연결) + 인앱 알림 원자 저장
└─ 미가입자 → 초대 저장(user_id = null, 알림 없음)
공통: 중복 PENDING 검사(이메일 기준) — 기존 PENDING이 만료됐으면 EXPIRED로 밀어내고 통과
     → 토큰 생성·digest 저장 → 커밋 후 이메일 발송 이벤트
```

- 유니크 제약 경합 → `DataIntegrityViolationException` → 409 변환 백스톱 유지(이메일 기준 인덱스).
- 만료된 PENDING을 생성 시점에 EXPIRED로 밀어내지 않으면 부분 유니크 인덱스에 걸려 재초대가 영구히 막힌다 — 이 전이가 재초대의 전제 조건이다.

## 5. 토큰 수락 API

`POST /v1/invitations/accept-by-token` — body `{token}`, 로그인 필요. 웹 `/invite` 페이지가 호출.

```
digest로 조회 + PESSIMISTIC_WRITE 행 락 (없으면 404 InvitationNotFound — 존재 비노출 유지)
→ 만료 검사: 만료면 EXPIRED 전이 + 409 INVITATION_EXPIRED
→ PENDING 검사 (409 INVITATION_NOT_PENDING)
→ 이메일 일치 검사: 로그인 유저 이메일 ≠ invitee_email → 403 INVITATION_EMAIL_MISMATCH
→ 이미 멤버 검사 (409 ALREADY_WORKSPACE_MEMBER)
→ 미가입자 초대였다면 invitee_user_id ← 로그인 유저
→ 멤버 INSERT + ACCEPTED 전이 → workspaceId 반환 (웹의 이동 목적지)
```

동시성: 신규 `findByTokenDigestForUpdate`가 행 락을 잡아 인앱 수락·취소와의 경합을 APP-63과 같은 방식으로 직렬화한다. 이미-멤버 검사는 락 획득 뒤 읽기(APP-63 리뷰에서 확립한 패턴).

### 기존 API 영향

| API | 변경 |
|---|---|
| 인앱 수락 / 거절 / 취소 | 앞단에 만료 검사 추가 — 만료면 EXPIRED 전이 + 409 INVITATION_EXPIRED |
| 대기 초대 목록 (ADMIN) | 미가입자 초대 포함 — invitee 조인을 leftJoin으로, 이메일은 초대 행에서 직접, 이름은 가입자만(미가입자는 null) |
| 초대·알림 응답 | `expiresAt` 추가 — lazy 전이라 DB status가 PENDING인 채 만료됐을 수 있어 웹이 즉시 판정할 근거 |

### 예외 정리

- 추가: `INVITATION_EXPIRED`(409), `INVITATION_EMAIL_MISMATCH`(403)
- 삭제: `INVITEE_NOT_FOUND`(404) — 생성 경로에서 미가입은 정상 분기
- 나머지 기존 예외 유지

## 6. 이메일 발송

- 의존성: AWS SDK v2 `software.amazon.awssdk:sesv2` 단일 추가. 리전 `ap-northeast-2`, 자격 증명은 SDK 기본 체인(배포 환경변수).
- 흐름: `CreateWorkspaceInvitationService`가 `WorkspaceInvitationCreatedEvent` 발행 → `@TransactionalEventListener(AFTER_COMMIT)` 리스너 → `SendInvitationEmailHandler`(application 포트) → infra의 SES 구현. 커밋 후 발송이므로 초대 저장 트랜잭션은 발송 실패와 무관.
- 실패 정책: WARN 로그만, 재시도 없음. 가입자는 인앱 알림이 남고, 미가입자는 만료 후 재초대가 복구 경로.
- 설정: `invitation.email.enabled`(로컬·테스트 `false` → 발송 대신 로그를 남기는 no-op 구현 주입), `invitation.email.from = no-reply@heymoa.app`. 링크 base URL은 기존 `app.web.base-url` 설정 재사용.
- 본문: 템플릿 엔진 없이 코틀린 문자열 HTML — 제목 "{초대자}님이 {워크스페이스} 워크스페이스에 초대했습니다", 본문에 수락 버튼(`{web-base-url}/invite?token=...`) + "링크는 1일 후 만료됩니다" 안내.

## 7. 웹 (heymoa-web)

- **신규 `/invite?token=...` 페이지**
  - 미로그인: 초대 안내 + 구글 로그인 버튼. `buildGoogleOAuthUrl(returnTo)`로 현재 경로(토큰 포함)를 보존 — `lib/auth/paths.ts` `allowedReturnPaths`에 `/invite` 추가
  - 로그인: accept-by-token mutation 호출 → 성공 시 `/w/{workspaceId}` 이동
  - 에러: 404 "유효하지 않은 초대 링크" / 409 EXPIRED "만료됨 — 관리자에게 재초대 요청" / 403 MISMATCH "이 초대는 다른 이메일용입니다. 해당 계정으로 로그인하세요" / 409 ALREADY_MEMBER는 홈 이동 + 안내
- **기존 화면**: 멤버 탭 대기 초대에 미가입자 행(이름 없이 이메일만)과 만료 표시, EXPIRED 상태 라벨. 알림 벨은 `expiresAt`으로 만료된 초대의 수락/거절 버튼 비활성.
- **계약 갱신**: 서버 openapi3.yml → `pnpm orval` → `lib/mocks/handlers.ts`에 명시적 목 추가.

## 8. 테스트

- **서버**
  - 도메인 단위: EXPIRED 전이(PENDING에서만), isExpired 경계, assignInvitee 규칙
  - 생성 IT: 미가입자 분기(알림 없음), 만료 PENDING 밀어내기 후 재초대, 이벤트 발행 검증
  - 토큰 수락 IT: 성공(가입자·미가입자 초대), 404, 만료 409, 이메일 불일치 403, 이미 멤버 409, 인앱 수락과의 경합(성공 1·실패 1 + 예외 타입 — APP-63 리뷰에서 확립한 검증 방식)
  - DocsTest: 신규 API 문서화 + INVITEE_NOT_FOUND 케이스 제거 + expiresAt 필드. 반복 401 문서화는 만들지 않는다(docs AGENTS.md ④)
  - E2E: 기존 회원 초대 생성 → 토큰 수락 → 멤버 확인 전 구간. SES는 전 테스트에서 `enabled=false`
- **웹**: vitest — `/invite` 상태별 렌더(미로그인·수락 중·에러별), mutation 호출, returnTo 보존, 멤버 탭 미가입자 행

## 9. 운영 체크리스트 (AWS 콘솔, 사용자 담당)

SES 도메인 인증은 완료 상태(heymoa.app, 서울 리전, DKIM 성공 — Linear "AWS SES 설정" 문서). 남은 것:

1. ~~`ses:SendEmail` 최소 권한 IAM 사용자 + 액세스 키 생성 → 배포 환경변수(`AWS_ACCESS_KEY_ID`/`AWS_SECRET_ACCESS_KEY`) 주입~~
2. **샌드박스 모드 주의**: 일일 200통·인증된 수신자만. 개발 중 수신 테스트는 인증된 `team.minswon@gmail.com`으로, 필요 시 팀원 주소 추가 인증
3. 실사용 전 프로덕션 액세스 신청

> **1번은 실제로 다르게 갔다 (2026-08-04, APP-377).** 배포 README가 "EC2에 AWS Access Key를
> 저장하지 않는다"고 못박고 있어 **액세스 키를 만들지 않고** `heymoa-ec2-role`에 인라인 정책
> `heymoa-ses-send`를 붙였다. 앱은 SDK 기본 체인이 IMDS에서 임시 자격증명을 받아 쓴다.
> 위 문장을 지우지 않고 남겨 둔 것은 **이 결정이 뒤집혔다는 사실 자체가 기록**이기 때문이다.
> 지금의 배선은 `deploy/app/README.md`가 정본이다.

## 10. 서브이슈 분할 (계획 단계에서 확정)

APP-63과 동일한 방식: 통합 브랜치 `feature/app-148-멤버-초대-이메일-발송-및-확대` 아래 서브이슈 브랜치 → 서브 PR → 마지막에 dev PR.

1. 마이그레이션 + 도메인 확장 (EXPIRED·토큰·이메일 컬럼)
2. 초대 생성 서비스 개편 + SES 발송 (이벤트·핸들러·no-op)
3. 토큰 수락 API + 기존 API 만료 검사
4. DocsTest·E2E·계약 산출 (expiresAt, 예외 정리 포함)
5. 웹 `/invite` 페이지 (returnTo 포함)
6. 웹 멤버 탭·알림 벨 반영 + 계약 갱신
