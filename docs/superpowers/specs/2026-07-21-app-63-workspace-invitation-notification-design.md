# APP-63 — 워크스페이스 멤버 초대 + 인앱 알림 MVP 설계

날짜: 2026-07-21 · 이슈: [APP-63](https://linear.app/minswon/issue/APP-63)

- 대상 저장소: `heymoa-server`(백엔드), `heymoa-web`(프론트엔드)
- 상태: 승인됨 (구현 전)

## 1. 목표와 범위

이미 가입한 사용자를 이메일로 워크스페이스에 초대하고, 초대받은 사용자가 인앱 알림에서 바로 수락/거절할 수 있게 한다.

**포함**: 초대 생성·조회·수락·거절·취소, 멤버 목록 조회, 인앱 알림 조회·읽음 처리.

**제외(보류)**: 이메일 발송, 실시간 소켓 알림, 미가입자 초대(초대 링크·만료·가입 이메일 대조), 강퇴, 가입 후 역할 변경, 일괄 초대, 초대 만료, 알림 페이지네이션.

## 2. 확정된 제품 규칙

- 초대는 해당 워크스페이스 **ADMIN만** 생성할 수 있고, 역할은 초대 시점에 `ADMIN` 또는 `MEMBER`로 지정한다. 가입 후 역할 변경은 없다.
- 초대 대상은 **이메일 입력 → 서버에서 users 조회**. 미가입 이메일이면 "사용자를 찾을 수 없음" 에러를 그대로 노출한다(이메일 열거 방지는 하지 않음).
- 이미 해당 워크스페이스 멤버인 사용자는 초대할 수 없다. (자기 자신 초대도 이 규칙으로 자동 차단)
- 같은 워크스페이스에 같은 사용자 대상 **PENDING 초대는 1건만** 존재할 수 있다. 거절·취소 후에는 새 PENDING 초대를 다시 만들 수 있다.
- 초대는 **만료되지 않는다**. 취소(ADMIN)·수락·거절(invitee)까지 PENDING 유지.
- 취소는 초대를 보낸 본인뿐 아니라 **해당 워크스페이스 ADMIN 누구나** 할 수 있다. (초대자 표시는 `inviter_user_id`로 유지)
- 수락 시 초대받은 워크스페이스의 멤버십만 추가하고, **기본 워크스페이스는 변경하지 않는다**.
- 초대 생성과 인앱 알림 저장은 **같은 DB 트랜잭션**으로 커밋한다.
- 알림은 DB 저장 + GET 조회(페이지 진입/새로고침 시)만. 알림 항목에서 바로 수락/거절한다(별도 초대 페이지 없음 — Facebook/Discord 친구 요청 패턴).
- 알림 스키마는 얇은 범용 구조(`type + resource_id`)로 두되, 이번엔 `WORKSPACE_INVITATION` 타입 하나만 구현한다. 복잡한 알림 시스템은 만들지 않는다.

## 3. DB 스키마 (신규 마이그레이션 `V3__invitation_notification.sql`)

기존 테이블 변경 없음. 신규 테이블 2개.

```sql
CREATE TABLE workspace_invitations
(
  id              VARCHAR(13)                 NOT NULL,
  workspace_id    VARCHAR(13)                 NOT NULL,
  inviter_user_id VARCHAR(13)                 NOT NULL,
  invitee_user_id VARCHAR(13)                 NOT NULL,
  role            VARCHAR(20)                 NOT NULL,
  status          VARCHAR(20)                 NOT NULL,
  created_at      TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at      TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_workspace_invitations PRIMARY KEY (id),
  CONSTRAINT ck_workspace_invitations_role CHECK (role IN ('ADMIN', 'MEMBER')),
  CONSTRAINT ck_workspace_invitations_status CHECK (status IN ('PENDING', 'ACCEPTED', 'DECLINED', 'CANCELED')),
  CONSTRAINT fk_workspace_invitations_workspace FOREIGN KEY (workspace_id) REFERENCES workspaces (id),
  CONSTRAINT fk_workspace_invitations_inviter FOREIGN KEY (inviter_user_id) REFERENCES users (id),
  CONSTRAINT fk_workspace_invitations_invitee FOREIGN KEY (invitee_user_id) REFERENCES users (id)
);

-- 중복 PENDING 초대를 DB 레벨에서 차단 (uk_transcription_sessions_note_open과 같은 partial unique 패턴)
CREATE UNIQUE INDEX uk_workspace_invitations_pending
  ON workspace_invitations (workspace_id, invitee_user_id)
  WHERE status = 'PENDING';

CREATE INDEX idx_workspace_invitations_workspace_status
  ON workspace_invitations (workspace_id, status);

CREATE TABLE notifications
(
  id          VARCHAR(13)                 NOT NULL,
  user_id     VARCHAR(13)                 NOT NULL, -- 수신자
  type        VARCHAR(30)                 NOT NULL,
  resource_id VARCHAR(13)                 NOT NULL, -- 지금은 workspace_invitations.id
  read_at     TIMESTAMP(6) WITH TIME ZONE,
  created_at  TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at  TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_notifications PRIMARY KEY (id),
  CONSTRAINT ck_notifications_type CHECK (type IN ('WORKSPACE_INVITATION')),
  CONSTRAINT fk_notifications_user FOREIGN KEY (user_id) REFERENCES users (id)
);

CREATE INDEX idx_notifications_user_created
  ON notifications (user_id, created_at DESC, id DESC);
```

`resource_id`는 FK를 걸지 않는다 — 타입별로 다른 테이블을 가리키는 범용 포인터이기 때문. 무결성은 애플리케이션(같은 트랜잭션 생성)이 보장한다.

## 4. 도메인 규칙 — 초대 상태 머신

```
PENDING → ACCEPTED   (invitee 본인)
PENDING → DECLINED   (invitee 본인)
PENDING → CANCELED   (해당 워크스페이스 ADMIN 누구나)
터미널 상태(ACCEPTED/DECLINED/CANCELED)에서는 어떤 전이도 불가 → InvitationNotPendingException
```

**초대 생성 검증 순서** (`CreateWorkspaceInvitationService`, 단일 트랜잭션):

1. `WorkspaceAccessHandler.requireAdmin(workspaceId, userId)` — 기존 핸들러 재사용
2. 이메일로 invitee 조회 → 없으면 404 (`InviteeNotFoundException`)
3. invitee가 이미 멤버면 409 (`AlreadyWorkspaceMemberException`)
4. PENDING 초대가 이미 있으면 409 (`DuplicatePendingInvitationException`) — 동시 생성 경합은 `uk_workspace_invitations_pending`이 백스톱
5. `workspace_invitations` insert + `AppendNotificationHandler`로 `notifications` insert → 함께 커밋

**수락 처리** (`AcceptWorkspaceInvitationService`, 단일 트랜잭션):

1. invitation 행 **비관적 락(SELECT FOR UPDATE)** 획득
2. invitee 본인 확인 (아니면 403), PENDING 확인 (아니면 409), 이미 멤버 확인 (아니면 409)
3. `workspace_members` insert → invitation을 ACCEPTED로 전이

동시 더블클릭, 수락 vs 취소 경합은 행 락이 직렬화한다. 초대 생성과 수락이 경합하면 이미 멤버인
사용자에게 PENDING 초대가 남을 수 있는데, 이 초대를 수락하는 경로는 2의 이미-멤버 검사가 409로
막는다 (멤버 INSERT는 커밋 시점까지 밀려 `uk_workspace_members_workspace_user` 위반을 서비스에서
잡을 수 없으므로 락 획득 뒤 읽기로 검사한다). 거절·취소도 같은 락 패턴을 쓴다.

## 5. API 계약

전부 인증 필수. SecurityConfig는 `anyRequest → authenticated`가 기본이므로 변경 없음. 응답은 기존 `AppResponse` 봉투, 식별자는 13자 TSID 문자열.

| 메서드 | 경로 | 권한 | 설명 |
|---|---|---|---|
| GET | `/v1/workspaces/{workspaceId}/members` | 멤버 | 멤버 목록: userId, name, email, image, role, joinedAt |
| POST | `/v1/workspaces/{workspaceId}/invitations` | ADMIN | body `{email, role}` → 201. 알림과 같은 트랜잭션 |
| GET | `/v1/workspaces/{workspaceId}/invitations` | ADMIN | PENDING 초대 목록: invitationId, invitee(name/email/image), role, inviterName, createdAt |
| DELETE | `/v1/workspaces/{workspaceId}/invitations/{invitationId}` | ADMIN | 취소 (CANCELED 전이) |
| POST | `/v1/invitations/{invitationId}/accept` | invitee 본인 | 수락 |
| POST | `/v1/invitations/{invitationId}/decline` | invitee 본인 | 거절 |
| GET | `/v1/notifications` | 본인 | 내 알림 최신순 최근 50개 고정 + `unreadCount` |
| PUT | `/v1/notifications/{notificationId}/read` | 본인 | 단건 읽음 처리 (멱등 — 이미 읽은 알림은 `read_at`을 덮어쓰지 않고 200) |

**알림 목록 응답 항목** — `NotificationQueryDao`가 invitation·workspace·inviter를 join한 `@QueryProjection` DTO:

```json
{
  "notificationId": "...",
  "type": "WORKSPACE_INVITATION",
  "readAt": null,
  "createdAt": "...",
  "invitation": {
    "invitationId": "...",
    "status": "PENDING",
    "role": "MEMBER",
    "workspaceId": "...",
    "workspaceName": "...",
    "inviterName": "..."
  }
}
```

프론트는 `invitation.status`로 분기한다: PENDING이면 수락/거절 버튼, 그 외는 상태 라벨(수락됨/거절됨/취소됨). 취소된 초대의 알림도 목록에 남는다.

**에러**: 기존 `BaseException`/`AppErrorType` 패턴으로 추가 — `InviteeNotFoundException`(404), `AlreadyWorkspaceMemberException`(409), `DuplicatePendingInvitationException`(409), `InvitationNotFoundException`(404), `InvitationNotPendingException`(409), invitee 아닌 사용자의 수락/거절은 403.

## 6. 백엔드 구조 (기존 아키텍처 규칙 준수)

**workspace 모듈에 추가**:

- `domain/WorkspaceInvitation.kt` (+ `WorkspaceInvitationStatus`) — private 생성자 + 정적 팩토리, 상태 전이는 도메인 메서드(`accept()`, `decline()`, `cancel()`)
- `application/` — `CreateWorkspaceInvitationService`, `AcceptWorkspaceInvitationService`, `DeclineWorkspaceInvitationService`, `CancelWorkspaceInvitationService`, `GetWorkspaceMembersService`, `GetWorkspaceInvitationsService`, `WorkspaceInvitationRepository`, 멤버/초대 목록용 QueryDao
- `presentation/api/` — 기존 빈 `WorkspaceMemberController`에 멤버 목록 API, 신규 `WorkspaceInvitationController`에 초대 4종

**신규 notification 모듈** (`com.heymoa.notification`):

- `domain/Notification.kt` (+ `NotificationType`)
- `application/` — `AppendNotificationHandler`(초대 서비스가 주입받아 같은 트랜잭션에서 save; 이후 다른 기능도 재사용하는 공용 Handler), `GetNotificationsService`, `MarkNotificationReadService`, `NotificationRepository`, `NotificationQueryDao`
- `presentation/api/NotificationController.kt`

의존 방향: `workspace Service → notification AppendNotificationHandler → NotificationRepository`. Service→Service 호출 없음.

## 7. 프론트엔드

**계약 갱신 순서(프로젝트 규칙)**: 서버 DocsTest 작성 → `./gradlew openapi3` → `openapi3.yml` 복사 → `pnpm orval` → `lib/mocks/handlers.ts`에 명시적 목 추가.

**알림 벨** — 신규 `components/notification/notification-bell.tsx`:

- `workspace-toolbar.tsx`에 벨 아이콘 버튼 추가. 배지 = `unreadCount`
- `useGetNotifications` 훅. TanStack Query 기본 refetch(마운트/윈도우 포커스)로 "페이지 진입/새로고침 시 조회"를 충족. 폴링 없음
- 드롭다운 항목: `type=WORKSPACE_INVITATION` && `status=PENDING`이면 수락/거절 버튼, 그 외 상태 라벨
- 수락/거절 클릭 → mutation → 성공 시 notifications + workspaces 쿼리 invalidate(수락 시 사이드바에 새 워크스페이스 반영) + 해당 알림 읽음 처리. 초대가 이미 취소된 경우 409 → 에러 토스트 + notifications invalidate

**멤버 탭** — `settings-dialog.tsx`의 `SettingsSection`에 `"members"` 추가, 신규 `components/settings/members-settings.tsx`:

- 멤버 목록(전 멤버 조회 가능)
- 내가 ADMIN이면: 이메일 + 역할 선택 초대 폼, PENDING 초대 목록 + 취소 버튼. 내 role은 멤버 목록 응답에서 내 userId로 판별
- 초대 실패(미가입/이미 멤버/중복 PENDING)는 서버 에러 메시지를 폼 아래 표시

기존 파일 수정은 세 곳뿐: `settings-dialog.tsx`(탭), `workspace-toolbar.tsx`(벨), `lib/mocks/handlers.ts`(목).

## 8. 테스트 계획

- **단위(Kotest)**: `WorkspaceInvitation` 상태 전이 규칙(터미널 상태 전이 거부 포함)
- **통합(IT, JUnit + AbstractIntegrationTest)**:
  - `CreateWorkspaceInvitationServiceIT` — 중복 PENDING 거부, 이미 멤버 거부, 미가입 이메일 404, 초대+알림 원자성(둘 다 커밋/둘 다 롤백)
  - `AcceptWorkspaceInvitationServiceIT` — 수락 성공(멤버 추가 + 기본 워크스페이스 불변), 동시 수락, 수락 vs 취소 경합
- **DocsTest**: `WorkspaceMemberControllerDocsTest`, `WorkspaceInvitationControllerDocsTest`, `NotificationControllerDocsTest` — 성공/400/401/403/핵심 예외 문서화
- **E2E**: 초대 생성 → 알림 조회 → 수락 → 멤버 목록 확인 핵심 플로우 1개
- **프론트(vitest)**: `notification-bell.test.tsx`, `members-settings.test.tsx`, 기존 contract test 패턴에 신규 스키마 추가

## 9. 구현 순서

1. 백엔드: 마이그레이션 → 도메인/리포지토리 → 서비스(TDD) → 컨트롤러 + DocsTest → `openapi3.yml` 산출
2. 프론트: `pnpm orval` → MSW 목 → 알림 벨 → 멤버 탭
3. 검증: 서버 테스트 전체, `pnpm test:run && pnpm lint && pnpm build`
