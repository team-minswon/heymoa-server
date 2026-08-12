# APP-63 워크스페이스 초대 + 인앱 알림 MVP Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 가입된 사용자를 이메일로 워크스페이스에 초대하고, 초대받은 사용자가 인앱 알림에서 바로 수락/거절할 수 있게 한다.

**Architecture:** 백엔드는 workspace 모듈에 초대 도메인, 신규 notification 모듈에 얇은 범용 알림(type + resource_id)을 추가한다. 초대 생성과 알림 저장은 같은 트랜잭션, 상태 전이는 비관적 락으로 직렬화한다. 프론트는 orval 생성 훅으로 알림 벨(수락/거절 인라인)과 설정 다이얼로그 멤버 탭을 붙인다.

**Tech Stack:** Kotlin/Spring Boot, JPA + Querydsl, Flyway, REST Docs(restdocs-api-spec), Kotest/MockK/JUnit5 — Next.js 16, TanStack Query, Orval, MSW, vitest.

**Spec:** `docs/superpowers/specs/2026-07-21-app-63-workspace-invitation-notification-design.md`

## Global Constraints

- 서버: `AGENTS.md` 아키텍처 규칙 전부 — 단일 유스케이스 Service, Service→Service 직접 호출 금지, `Service → Handler → Repository` 단방향, 조회는 QueryDao + `@QueryProjection`, 외부 식별자는 13자 TSID `String`, 엔티티는 private 생성자 + 정적 팩토리 + `protected set`.
- 서버 컨트롤러 문서화 전에 `src/test/kotlin/com/heymoa/support/docs/AGENTS.md` 필독. 문서 식별자는 `{operationId}_Success`, `{operationId}_{ExceptionName}`, `{operationId}_Unauthorized`, `{operationId}_Forbidden`, `{operationId}_BadRequest`.
- 서버 테스트: 단위는 Kotest `DescribeSpec` + MockK, 통합은 JUnit5 + `AbstractIntegrationTest`(클래스명 `XxxIT`), E2E는 `AbstractE2eTest`(`XxxE2eTest`), 메서드명은 한글 backtick.
- 프론트: API 호출은 orval 생성 훅만, MSW 목은 `success: true` 명시적 override, 커밋 전 `pnpm test:run && pnpm lint && pnpm build`.
- 브랜치: 서버는 `feature/workspace-invitation-mvp`(이미 존재), 웹은 동일 이름으로 새로 생성.
- 커밋 메시지는 기존 스타일(`feat: ...` 한글) 유지.

## 파일 구조 요약

**heymoa-server (신규)**

```
src/main/resources/db/migration/V3__invitation_notification.sql
src/main/kotlin/com/heymoa/workspace/domain/WorkspaceInvitation.kt
src/main/kotlin/com/heymoa/workspace/domain/WorkspaceInvitationStatus.kt
src/main/kotlin/com/heymoa/workspace/application/WorkspaceInvitationRepository.kt
src/main/kotlin/com/heymoa/workspace/application/{Create,Accept,Decline,Cancel}WorkspaceInvitationService.kt
src/main/kotlin/com/heymoa/workspace/application/GetWorkspaceMembersService.kt
src/main/kotlin/com/heymoa/workspace/application/GetWorkspaceInvitationsService.kt
src/main/kotlin/com/heymoa/workspace/application/WorkspaceMemberQueryDao.kt / WorkspaceInvitationQueryDao.kt
src/main/kotlin/com/heymoa/workspace/application/dto|exception/... (아래 태스크 참조)
src/main/kotlin/com/heymoa/workspace/infra/persistence/WorkspaceInvitation*.kt, *QueryDaoImpl.kt
src/main/kotlin/com/heymoa/workspace/presentation/api/WorkspaceInvitationController.kt (+dto)
src/main/kotlin/com/heymoa/notification/...(domain/application/infra/presentation 전체)
```

**heymoa-server (수정)**: `AppErrorType.kt`(enum 값 추가), `GlobalExceptionHandler.kt`(매핑 추가), `UserRepository.kt`+`UserRepositoryImpl.kt`+`UserJpaRepository.kt`(`findByEmail` 추가), `WorkspaceMemberController.kt`(빈 껍데기 채움).

**heymoa-web (신규)**: `components/notification/notification-bell.tsx`(+test), `components/settings/members-settings.tsx`(+test), orval 생성물.

**heymoa-web (수정)**: `openapi3.yml`(서버 산출물 복사), `lib/mocks/handlers.ts`, `components/settings/settings-dialog.tsx`, `components/workspace/workspace-toolbar.tsx`.

---

### Task 1: V3 마이그레이션 + WorkspaceInvitation 도메인

**Files:**
- Create: `src/main/resources/db/migration/V3__invitation_notification.sql`
- Create: `src/main/kotlin/com/heymoa/workspace/domain/WorkspaceInvitationStatus.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/domain/WorkspaceInvitation.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/application/WorkspaceInvitationRepository.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/infra/persistence/WorkspaceInvitationJpaRepository.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/infra/persistence/WorkspaceInvitationRepositoryImpl.kt`
- Test: `src/test/kotlin/com/heymoa/workspace/domain/WorkspaceInvitationTest.kt`

**Interfaces:**
- Consumes: `AuditableEntity`, `WorkspaceMemberRole`(기존)
- Produces: `WorkspaceInvitation.create(workspaceId, inviterUserId, inviteeUserId, role): WorkspaceInvitation`, 도메인 메서드 `accept()`, `decline()`, `cancel()`, `WorkspaceInvitationStatus { PENDING, ACCEPTED, DECLINED, CANCELED }`, `WorkspaceInvitationRepository { save, findById, findByIdForUpdate, existsPending(workspaceId, inviteeUserId) }`

- [ ] **Step 1: 마이그레이션 작성** — 스펙 §3의 SQL 그대로 (notifications 테이블 포함, Task 2에서 엔티티가 사용):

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

CREATE UNIQUE INDEX uk_workspace_invitations_pending
  ON workspace_invitations (workspace_id, invitee_user_id)
  WHERE status = 'PENDING';

CREATE INDEX idx_workspace_invitations_workspace_status
  ON workspace_invitations (workspace_id, status);

CREATE TABLE notifications
(
  id          VARCHAR(13)                 NOT NULL,
  user_id     VARCHAR(13)                 NOT NULL,
  type        VARCHAR(30)                 NOT NULL,
  resource_id VARCHAR(13)                 NOT NULL,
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

- [ ] **Step 2: 실패하는 단위 테스트 작성** (Kotest DescribeSpec, 기존 `CreateWorkspaceServiceTest` 스타일):

```kotlin
package com.heymoa.workspace.domain

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

class WorkspaceInvitationTest : DescribeSpec({
    fun pendingInvitation() = WorkspaceInvitation.create(
        workspaceId = "0HZXEC1MK6P2M",
        inviterUserId = "0HZXEC1MK6P2N",
        inviteeUserId = "0HZXEC1MK6P2P",
        role = WorkspaceMemberRole.MEMBER,
    )

    describe("create") {
        it("PENDING 상태로 생성된다") {
            pendingInvitation().status shouldBe WorkspaceInvitationStatus.PENDING
        }
        it("자기 자신 초대는 생성할 수 없다") {
            shouldThrow<IllegalArgumentException> {
                WorkspaceInvitation.create("0HZXEC1MK6P2M", "0HZXEC1MK6P2N", "0HZXEC1MK6P2N", WorkspaceMemberRole.MEMBER)
            }
        }
    }

    describe("상태 전이") {
        it("PENDING에서 수락하면 ACCEPTED가 된다") {
            val invitation = pendingInvitation()
            invitation.accept()
            invitation.status shouldBe WorkspaceInvitationStatus.ACCEPTED
        }
        it("PENDING에서 거절하면 DECLINED가 된다") {
            val invitation = pendingInvitation()
            invitation.decline()
            invitation.status shouldBe WorkspaceInvitationStatus.DECLINED
        }
        it("PENDING에서 취소하면 CANCELED가 된다") {
            val invitation = pendingInvitation()
            invitation.cancel()
            invitation.status shouldBe WorkspaceInvitationStatus.CANCELED
        }
        it("터미널 상태에서는 어떤 전이도 불가하다") {
            listOf<Pair<(WorkspaceInvitation) -> Unit, (WorkspaceInvitation) -> Unit>>(
                Pair({ it.accept() }, { it.decline() }),
                Pair({ it.decline() }, { it.accept() }),
                Pair({ it.cancel() }, { it.accept() }),
            ).forEach { (first, second) ->
                val invitation = pendingInvitation()
                first(invitation)
                shouldThrow<IllegalStateException> { second(invitation) }
            }
        }
    }
})
```

- [ ] **Step 3: 실패 확인** — Run: `./gradlew test --tests "com.heymoa.workspace.domain.WorkspaceInvitationTest"` / Expected: 컴파일 실패(클래스 없음)

- [ ] **Step 4: 도메인 구현**

`WorkspaceInvitationStatus.kt`:

```kotlin
package com.heymoa.workspace.domain

enum class WorkspaceInvitationStatus {
    PENDING,
    ACCEPTED,
    DECLINED,
    CANCELED,
}
```

`WorkspaceInvitation.kt` (기존 `Workspace` 엔티티 패턴 — private 생성자 + 정적 팩토리 + `protected set`):

```kotlin
package com.heymoa.workspace.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table

@Entity
@Table(name = "workspace_invitations")
class WorkspaceInvitation private constructor(
    @Column(length = 13, nullable = false, updatable = false)
    val workspaceId: String,
    @Column(length = 13, nullable = false, updatable = false)
    val inviterUserId: String,
    @Column(length = 13, nullable = false, updatable = false)
    val inviteeUserId: String,
    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false, updatable = false)
    val role: WorkspaceMemberRole,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    var status: WorkspaceInvitationStatus = WorkspaceInvitationStatus.PENDING
        protected set

    fun accept() = transitionTo(WorkspaceInvitationStatus.ACCEPTED)

    fun decline() = transitionTo(WorkspaceInvitationStatus.DECLINED)

    fun cancel() = transitionTo(WorkspaceInvitationStatus.CANCELED)

    private fun transitionTo(next: WorkspaceInvitationStatus) {
        check(status == WorkspaceInvitationStatus.PENDING) { "PENDING 상태의 초대만 처리할 수 있습니다." }
        status = next
    }

    companion object {
        fun create(
            workspaceId: String,
            inviterUserId: String,
            inviteeUserId: String,
            role: WorkspaceMemberRole,
        ): WorkspaceInvitation {
            require(inviterUserId != inviteeUserId) { "자기 자신을 초대할 수 없습니다." }
            return WorkspaceInvitation(workspaceId, inviterUserId, inviteeUserId, role)
        }
    }
}
```

- [ ] **Step 5: 통과 확인** — Run: `./gradlew test --tests "com.heymoa.workspace.domain.WorkspaceInvitationTest"` / Expected: PASS

- [ ] **Step 6: 리포지토리 작성** (테스트는 Task 3의 IT가 커버 — 위임 코드라 단위 테스트 없음, YAGNI)

`application/WorkspaceInvitationRepository.kt`:

```kotlin
package com.heymoa.workspace.application

import com.heymoa.workspace.domain.WorkspaceInvitation

interface WorkspaceInvitationRepository {
    fun save(invitation: WorkspaceInvitation): WorkspaceInvitation

    fun findById(id: String): WorkspaceInvitation?

    fun findByIdForUpdate(id: String): WorkspaceInvitation?

    fun existsPending(workspaceId: String, inviteeUserId: String): Boolean
}
```

`infra/persistence/WorkspaceInvitationJpaRepository.kt`:

```kotlin
package com.heymoa.workspace.infra.persistence

import com.heymoa.workspace.domain.WorkspaceInvitation
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface WorkspaceInvitationJpaRepository : JpaRepository<WorkspaceInvitation, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from WorkspaceInvitation i where i.id = :id")
    fun findByIdForUpdate(@Param("id") id: String): WorkspaceInvitation?

    fun existsByWorkspaceIdAndInviteeUserIdAndStatus(
        workspaceId: String,
        inviteeUserId: String,
        status: WorkspaceInvitationStatus,
    ): Boolean
}
```

`infra/persistence/WorkspaceInvitationRepositoryImpl.kt`:

```kotlin
package com.heymoa.workspace.infra.persistence

import com.heymoa.workspace.application.WorkspaceInvitationRepository
import com.heymoa.workspace.domain.WorkspaceInvitation
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class WorkspaceInvitationRepositoryImpl(
    private val workspaceInvitationJpaRepository: WorkspaceInvitationJpaRepository,
) : WorkspaceInvitationRepository {
    override fun save(invitation: WorkspaceInvitation): WorkspaceInvitation =
        workspaceInvitationJpaRepository.save(invitation)

    override fun findById(id: String): WorkspaceInvitation? =
        workspaceInvitationJpaRepository.findByIdOrNull(id)

    override fun findByIdForUpdate(id: String): WorkspaceInvitation? =
        workspaceInvitationJpaRepository.findByIdForUpdate(id)

    override fun existsPending(workspaceId: String, inviteeUserId: String): Boolean =
        workspaceInvitationJpaRepository.existsByWorkspaceIdAndInviteeUserIdAndStatus(
            workspaceId,
            inviteeUserId,
            WorkspaceInvitationStatus.PENDING,
        )
}
```

- [ ] **Step 7: 마이그레이션 검증** — 기존 `InitialSchemaIT` 패턴 확인 후 전체 IT가 V3를 적용하는지 확인: `./gradlew integrationTest --tests "com.heymoa.support.InitialSchemaIT"` (없다면 아무 IT 하나 실행해 Flyway 적용 성공 확인) / Expected: PASS

- [ ] **Step 8: 커밋**

```bash
git add src/main/resources/db/migration/V3__invitation_notification.sql src/main/kotlin/com/heymoa/workspace src/test/kotlin/com/heymoa/workspace/domain
git commit -m "feat: 워크스페이스 초대 도메인과 스키마 추가"
```

---

### Task 2: Notification 도메인 + AppendNotificationHandler

**Files:**
- Create: `src/main/kotlin/com/heymoa/notification/domain/NotificationType.kt`
- Create: `src/main/kotlin/com/heymoa/notification/domain/Notification.kt`
- Create: `src/main/kotlin/com/heymoa/notification/application/NotificationRepository.kt`
- Create: `src/main/kotlin/com/heymoa/notification/application/AppendNotificationHandler.kt`
- Create: `src/main/kotlin/com/heymoa/notification/infra/persistence/NotificationJpaRepository.kt`
- Create: `src/main/kotlin/com/heymoa/notification/infra/persistence/NotificationRepositoryImpl.kt`
- Test: `src/test/kotlin/com/heymoa/notification/domain/NotificationTest.kt`

**Interfaces:**
- Consumes: `AuditableEntity`, V3 `notifications` 테이블(Task 1)
- Produces: `Notification.workspaceInvitation(recipientUserId, invitationId): Notification`, `Notification.markRead(now: Instant)`(멱등), `AppendNotificationHandler.appendWorkspaceInvitation(recipientUserId, invitationId): Notification`, `NotificationRepository { save, findById }`

- [ ] **Step 1: 실패하는 단위 테스트 작성**

```kotlin
package com.heymoa.notification.domain

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import java.time.Instant

class NotificationTest : DescribeSpec({
    describe("markRead") {
        it("읽지 않은 알림에 읽은 시각을 기록한다") {
            val notification = Notification.workspaceInvitation("0HZXEC1MK6P2P", "0HZXEC1MK6P2Q")
            val now = Instant.parse("2026-07-21T00:00:00Z")
            notification.markRead(now)
            notification.readAt shouldBe now
        }
        it("이미 읽은 알림의 read_at은 덮어쓰지 않는다") {
            val notification = Notification.workspaceInvitation("0HZXEC1MK6P2P", "0HZXEC1MK6P2Q")
            val first = Instant.parse("2026-07-21T00:00:00Z")
            notification.markRead(first)
            notification.markRead(first.plusSeconds(60))
            notification.readAt shouldBe first
        }
    }
})
```

- [ ] **Step 2: 실패 확인** — Run: `./gradlew test --tests "com.heymoa.notification.domain.NotificationTest"` / Expected: 컴파일 실패

- [ ] **Step 3: 구현**

`NotificationType.kt`:

```kotlin
package com.heymoa.notification.domain

enum class NotificationType {
    WORKSPACE_INVITATION,
}
```

`Notification.kt`:

```kotlin
package com.heymoa.notification.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(name = "notifications")
class Notification private constructor(
    @Column(length = 13, nullable = false, updatable = false)
    val userId: String,
    @Enumerated(EnumType.STRING)
    @Column(length = 30, nullable = false, updatable = false)
    val type: NotificationType,
    @Column(length = 13, nullable = false, updatable = false)
    val resourceId: String,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column
    var readAt: Instant? = null
        protected set

    fun markRead(now: Instant) {
        if (readAt == null) {
            readAt = now
        }
    }

    companion object {
        fun workspaceInvitation(recipientUserId: String, invitationId: String): Notification =
            Notification(
                userId = recipientUserId,
                type = NotificationType.WORKSPACE_INVITATION,
                resourceId = invitationId,
            )
    }
}
```

`application/NotificationRepository.kt`:

```kotlin
package com.heymoa.notification.application

import com.heymoa.notification.domain.Notification

interface NotificationRepository {
    fun save(notification: Notification): Notification

    fun findById(id: String): Notification?
}
```

`application/AppendNotificationHandler.kt` (공용 Handler — 초대 서비스가 같은 트랜잭션에서 호출, 이후 다른 기능도 재사용):

```kotlin
package com.heymoa.notification.application

import com.heymoa.notification.domain.Notification
import org.springframework.stereotype.Component

@Component
class AppendNotificationHandler(private val notificationRepository: NotificationRepository) {
    fun appendWorkspaceInvitation(recipientUserId: String, invitationId: String): Notification =
        notificationRepository.save(Notification.workspaceInvitation(recipientUserId, invitationId))
}
```

`infra/persistence/NotificationJpaRepository.kt`:

```kotlin
package com.heymoa.notification.infra.persistence

import com.heymoa.notification.domain.Notification
import org.springframework.data.jpa.repository.JpaRepository

interface NotificationJpaRepository : JpaRepository<Notification, String>
```

`infra/persistence/NotificationRepositoryImpl.kt`:

```kotlin
package com.heymoa.notification.infra.persistence

import com.heymoa.notification.application.NotificationRepository
import com.heymoa.notification.domain.Notification
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class NotificationRepositoryImpl(private val notificationJpaRepository: NotificationJpaRepository) :
    NotificationRepository {
    override fun save(notification: Notification): Notification = notificationJpaRepository.save(notification)

    override fun findById(id: String): Notification? = notificationJpaRepository.findByIdOrNull(id)
}
```

- [ ] **Step 4: 통과 확인** — Run: `./gradlew test --tests "com.heymoa.notification.domain.NotificationTest"` / Expected: PASS

- [ ] **Step 5: 커밋**

```bash
git add src/main/kotlin/com/heymoa/notification src/test/kotlin/com/heymoa/notification
git commit -m "feat: 인앱 알림 도메인과 AppendNotificationHandler 추가"
```

---

### Task 3: 초대 생성 서비스 (예외 + 알림 원자성)

**Files:**
- Modify: `src/main/kotlin/com/heymoa/user/application/UserRepository.kt` (`findByEmail` 추가)
- Modify: `src/main/kotlin/com/heymoa/user/infra/persistence/UserRepositoryImpl.kt`
- Modify: `src/main/kotlin/com/heymoa/user/infra/persistence/UserJpaRepository.kt`
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/response/AppErrorType.kt`
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/GlobalExceptionHandler.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/application/exception/InviteeNotFoundException.kt` 외 예외 5종
- Create: `src/main/kotlin/com/heymoa/workspace/application/dto/CreateWorkspaceInvitationCommand.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/application/dto/WorkspaceInvitationResult.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/application/CreateWorkspaceInvitationService.kt`
- Test: `src/test/kotlin/com/heymoa/workspace/application/CreateWorkspaceInvitationServiceIT.kt`

**Interfaces:**
- Consumes: `WorkspaceAccessHandler.requireAdmin`(기존), `WorkspaceInvitationRepository`(Task 1), `AppendNotificationHandler`(Task 2), `WorkspaceMemberRepository.findByWorkspaceIdAndUserId`(기존)
- Produces: `CreateWorkspaceInvitationService.invoke(CreateWorkspaceInvitationCommand(workspaceId, inviterUserId, email, role)): WorkspaceInvitationResult(invitationId, workspaceId, inviteeUserId, role, status)`, 예외: `InviteeNotFoundException`, `AlreadyWorkspaceMemberException`, `DuplicatePendingInvitationException`, `InvitationNotFoundException`, `InvitationNotPendingException`, `InvitationAccessDeniedException`

- [ ] **Step 1: 예외/에러타입 먼저 추가** (기존 예외 패턴 그대로 — 파일당 클래스 1개, `workspace/application/exception/`에 생성)

```kotlin
// InviteeNotFoundException.kt / AlreadyWorkspaceMemberException.kt / DuplicatePendingInvitationException.kt
// InvitationNotFoundException.kt / InvitationNotPendingException.kt / InvitationAccessDeniedException.kt
// 전부 동일 형태:
package com.heymoa.workspace.application.exception

import com.heymoa.common.domain.BaseException

class InviteeNotFoundException(message: String? = null, cause: Throwable? = null) : BaseException(message, cause)
```

`AppErrorType.kt`의 `// workspace` 섹션에 추가:

```kotlin
    INVITEE_NOT_FOUND(HttpStatus.NOT_FOUND, "초대할 사용자를 찾을 수 없습니다."),
    ALREADY_WORKSPACE_MEMBER(HttpStatus.CONFLICT, "이미 워크스페이스 멤버입니다."),
    DUPLICATE_PENDING_INVITATION(HttpStatus.CONFLICT, "이미 대기 중인 초대가 있습니다."),
    INVITATION_NOT_FOUND(HttpStatus.NOT_FOUND, "초대를 찾을 수 없습니다."),
    INVITATION_NOT_PENDING(HttpStatus.CONFLICT, "이미 처리된 초대입니다."),
    INVITATION_ACCESS_DENIED(HttpStatus.FORBIDDEN, "초대를 처리할 권한이 없습니다."),
```

`GlobalExceptionHandler.kt`의 `when (e)` 블록에 매핑 추가:

```kotlin
            is InviteeNotFoundException -> AppErrorType.INVITEE_NOT_FOUND
            is AlreadyWorkspaceMemberException -> AppErrorType.ALREADY_WORKSPACE_MEMBER
            is DuplicatePendingInvitationException -> AppErrorType.DUPLICATE_PENDING_INVITATION
            is InvitationNotFoundException -> AppErrorType.INVITATION_NOT_FOUND
            is InvitationNotPendingException -> AppErrorType.INVITATION_NOT_PENDING
            is InvitationAccessDeniedException -> AppErrorType.INVITATION_ACCESS_DENIED
```

`UserRepository`에 `fun findByEmail(email: String): User?` 추가, Impl은 `userJpaRepository.findByEmail(email)` 위임, `UserJpaRepository`에 `fun findByEmail(email: String): User?` 추가.

- [ ] **Step 2: DTO 작성**

```kotlin
// CreateWorkspaceInvitationCommand.kt
package com.heymoa.workspace.application.dto

import com.heymoa.workspace.domain.WorkspaceMemberRole

data class CreateWorkspaceInvitationCommand(
    val workspaceId: String,
    val inviterUserId: String,
    val email: String,
    val role: WorkspaceMemberRole,
)
```

```kotlin
// WorkspaceInvitationResult.kt
package com.heymoa.workspace.application.dto

import com.heymoa.workspace.domain.WorkspaceInvitation
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import com.heymoa.workspace.domain.WorkspaceMemberRole

data class WorkspaceInvitationResult(
    val invitationId: String,
    val workspaceId: String,
    val inviteeUserId: String,
    val role: WorkspaceMemberRole,
    val status: WorkspaceInvitationStatus,
) {
    companion object {
        fun from(invitation: WorkspaceInvitation): WorkspaceInvitationResult = WorkspaceInvitationResult(
            invitationId = requireNotNull(invitation.id) { "저장된 초대 ID가 없습니다." },
            workspaceId = invitation.workspaceId,
            inviteeUserId = invitation.inviteeUserId,
            role = invitation.role,
            status = invitation.status,
        )
    }
}
```

- [ ] **Step 3: 실패하는 IT 작성** (`AbstractIntegrationTest` 확장, 픽스처 생성 방식은 기존 `CreateWorkspaceServiceIT` 참고해서 동일하게 맞출 것):

```kotlin
package com.heymoa.workspace.application

// import는 CreateWorkspaceServiceIT 스타일에 맞춤
class CreateWorkspaceInvitationServiceIT : AbstractIntegrationTest() {
    // @Autowired: createWorkspaceInvitationService, workspaceInvitationRepository,
    //             notificationJpaRepository, 픽스처 저장용 리포지토리들

    @Test
    fun `ADMIN이 가입된 사용자를 초대하면 초대와 알림이 함께 저장된다`() {
        // given: 워크스페이스 + ADMIN 멤버 + 미소속 사용자(invitee) 저장
        // when: createWorkspaceInvitationService(command(email = invitee.email, role = MEMBER))
        // then: result.status == PENDING
        //       workspaceInvitationRepository.findById(result.invitationId) != null
        //       notifications에 userId=invitee.id, type=WORKSPACE_INVITATION, resourceId=result.invitationId 행 존재
    }

    @Test
    fun `ADMIN이 아니면 초대를 생성할 수 없다`() {
        // given: MEMBER 역할 멤버
        // expect: assertThatThrownBy { ... }.isInstanceOf(WorkspaceAccessDeniedException::class.java)
    }

    @Test
    fun `미가입 이메일이면 InviteeNotFoundException`() { /* email = "none@heymoa.com" */ }

    @Test
    fun `이미 멤버인 사용자는 초대할 수 없다`() { /* invitee를 먼저 멤버로 저장 → AlreadyWorkspaceMemberException */ }

    @Test
    fun `PENDING 초대가 이미 있으면 중복 초대를 거부한다`() {
        // 첫 초대 성공 → 같은 대상 재초대 → DuplicatePendingInvitationException
    }

    @Test
    fun `거절된 초대가 있으면 새 초대를 다시 생성할 수 있다`() {
        // 첫 초대 → decline 전이 저장 → 재초대 성공
    }
}
```

각 `// given/when/then` 주석 블록은 실제 코드로 채운다. 픽스처는 `User`, `Workspace.create`, `WorkspaceMember` 생성자를 직접 사용.

- [ ] **Step 4: 실패 확인** — Run: `./gradlew integrationTest --tests "com.heymoa.workspace.application.CreateWorkspaceInvitationServiceIT"` / Expected: 컴파일 실패(서비스 없음)

- [ ] **Step 5: 서비스 구현**

```kotlin
package com.heymoa.workspace.application

import com.heymoa.notification.application.AppendNotificationHandler
import com.heymoa.user.application.UserRepository
import com.heymoa.workspace.application.dto.CreateWorkspaceInvitationCommand
import com.heymoa.workspace.application.dto.WorkspaceInvitationResult
import com.heymoa.workspace.application.exception.AlreadyWorkspaceMemberException
import com.heymoa.workspace.application.exception.DuplicatePendingInvitationException
import com.heymoa.workspace.application.exception.InviteeNotFoundException
import com.heymoa.workspace.domain.WorkspaceInvitation
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class CreateWorkspaceInvitationService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val userRepository: UserRepository,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
    private val workspaceInvitationRepository: WorkspaceInvitationRepository,
    private val appendNotificationHandler: AppendNotificationHandler,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: CreateWorkspaceInvitationCommand): WorkspaceInvitationResult {
        workspaceAccessHandler.requireAdmin(command.workspaceId, command.inviterUserId)

        val invitee = userRepository.findByEmail(command.email) ?: throw InviteeNotFoundException()
        val inviteeId = requireNotNull(invitee.id) { "invitee ID가 없습니다." }

        if (workspaceMemberRepository.findByWorkspaceIdAndUserId(command.workspaceId, inviteeId) != null) {
            throw AlreadyWorkspaceMemberException()
        }
        if (workspaceInvitationRepository.existsPending(command.workspaceId, inviteeId)) {
            throw DuplicatePendingInvitationException()
        }

        val invitation = workspaceInvitationRepository.save(
            WorkspaceInvitation.create(
                workspaceId = command.workspaceId,
                inviterUserId = command.inviterUserId,
                inviteeUserId = inviteeId,
                role = command.role,
            ),
        )
        val invitationId = requireNotNull(invitation.id) { "저장된 초대 ID가 없습니다." }
        appendNotificationHandler.appendWorkspaceInvitation(inviteeId, invitationId)

        log.info("워크스페이스 초대 생성: workspaceId={}, invitationId={}", command.workspaceId, invitationId)
        return WorkspaceInvitationResult.from(invitation)
    }
}
```

참고: 자기 자신 초대는 inviter가 이미 멤버(ADMIN)이므로 `AlreadyWorkspaceMemberException`으로 걸러진다.

- [ ] **Step 6: 통과 확인** — Run: `./gradlew integrationTest --tests "com.heymoa.workspace.application.CreateWorkspaceInvitationServiceIT"` / Expected: PASS

- [ ] **Step 7: 커밋**

```bash
git add -A src/main/kotlin src/test/kotlin
git commit -m "feat: 워크스페이스 초대 생성 서비스와 알림 원자 저장 추가"
```

---

### Task 4: 수락/거절/취소 서비스 (비관적 락 + 동시성 IT)

**Files:**
- Create: `src/main/kotlin/com/heymoa/workspace/application/AcceptWorkspaceInvitationService.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/application/DeclineWorkspaceInvitationService.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/application/CancelWorkspaceInvitationService.kt`
- Test: `src/test/kotlin/com/heymoa/workspace/application/AcceptWorkspaceInvitationServiceIT.kt`

**Interfaces:**
- Consumes: `WorkspaceInvitationRepository.findByIdForUpdate`(Task 1), `WorkspaceMemberRepository.save`(기존), `WorkspaceAccessHandler.requireAdmin`(기존), Task 3 예외들
- Produces: `AcceptWorkspaceInvitationService.invoke(invitationId: String, userId: String): WorkspaceInvitationResult`, `DeclineWorkspaceInvitationService.invoke(invitationId: String, userId: String): WorkspaceInvitationResult`, `CancelWorkspaceInvitationService.invoke(workspaceId: String, invitationId: String, userId: String): WorkspaceInvitationResult`

- [ ] **Step 1: 실패하는 IT 작성**

```kotlin
package com.heymoa.workspace.application

class AcceptWorkspaceInvitationServiceIT : AbstractIntegrationTest() {
    @Test
    fun `초대를 수락하면 멤버가 추가되고 기본 워크스페이스는 유지된다`() {
        // given: 워크스페이스A(admin), invitee(기본 워크스페이스 = 자신의 워크스페이스B), PENDING 초대
        // when: acceptWorkspaceInvitationService(invitationId, invitee.id)
        // then: workspace_members에 (A, invitee, 초대의 role) 행 존재
        //       초대 status == ACCEPTED
        //       invitee.defaultWorkspaceId == B (불변)
    }

    @Test
    fun `invitee가 아닌 사용자는 수락할 수 없다`() {
        // 제3의 사용자로 수락 시도 → InvitationAccessDeniedException
    }

    @Test
    fun `PENDING이 아닌 초대는 수락할 수 없다`() {
        // 취소된 초대 수락 시도 → InvitationNotPendingException
    }

    @Test
    fun `동시에 두 번 수락해도 멤버는 한 번만 추가된다`() {
        // ExecutorService(2) + CountDownLatch로 동시에 accept 호출
        // then: 성공 1회, 나머지는 InvitationNotPendingException
        //       workspace_members에 해당 (workspaceId, userId) 행이 정확히 1개
    }

    @Test
    fun `수락과 취소가 경합하면 한쪽만 성공한다`() {
        // 스레드1 accept, 스레드2 cancel 동시 실행
        // then: 최종 status는 ACCEPTED 또는 CANCELED 중 하나
        //       ACCEPTED면 멤버 행 존재, CANCELED면 멤버 행 없음 (교차 상태 없음)
    }
}
```

주석 블록은 실제 코드로 채운다. 동시성 테스트에서 트랜잭션 경계를 위해 서비스 호출을 스레드별로 그대로 호출한다(서비스가 `@Transactional`이므로 각 호출이 독립 트랜잭션).

- [ ] **Step 2: 실패 확인** — Run: `./gradlew integrationTest --tests "com.heymoa.workspace.application.AcceptWorkspaceInvitationServiceIT"` / Expected: 컴파일 실패

- [ ] **Step 3: 서비스 3개 구현**

```kotlin
// AcceptWorkspaceInvitationService.kt
package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.WorkspaceInvitationResult
import com.heymoa.workspace.application.exception.InvitationAccessDeniedException
import com.heymoa.workspace.application.exception.InvitationNotFoundException
import com.heymoa.workspace.application.exception.InvitationNotPendingException
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import com.heymoa.workspace.domain.WorkspaceMember
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class AcceptWorkspaceInvitationService(
    private val workspaceInvitationRepository: WorkspaceInvitationRepository,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(invitationId: String, userId: String): WorkspaceInvitationResult {
        val invitation = workspaceInvitationRepository.findByIdForUpdate(invitationId)
            ?: throw InvitationNotFoundException()
        if (invitation.inviteeUserId != userId) {
            throw InvitationAccessDeniedException()
        }
        if (invitation.status != WorkspaceInvitationStatus.PENDING) {
            throw InvitationNotPendingException()
        }

        workspaceMemberRepository.save(
            WorkspaceMember(
                workspaceId = invitation.workspaceId,
                userId = userId,
                role = invitation.role,
            ),
        )
        invitation.accept()

        log.info("워크스페이스 초대 수락: invitationId={}, userId={}", invitationId, userId)
        return WorkspaceInvitationResult.from(invitation)
    }
}
```

```kotlin
// DeclineWorkspaceInvitationService.kt — accept와 동일 구조에서 멤버 저장 없이 invitation.decline()만 호출
package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.WorkspaceInvitationResult
import com.heymoa.workspace.application.exception.InvitationAccessDeniedException
import com.heymoa.workspace.application.exception.InvitationNotFoundException
import com.heymoa.workspace.application.exception.InvitationNotPendingException
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class DeclineWorkspaceInvitationService(
    private val workspaceInvitationRepository: WorkspaceInvitationRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(invitationId: String, userId: String): WorkspaceInvitationResult {
        val invitation = workspaceInvitationRepository.findByIdForUpdate(invitationId)
            ?: throw InvitationNotFoundException()
        if (invitation.inviteeUserId != userId) {
            throw InvitationAccessDeniedException()
        }
        if (invitation.status != WorkspaceInvitationStatus.PENDING) {
            throw InvitationNotPendingException()
        }
        invitation.decline()

        log.info("워크스페이스 초대 거절: invitationId={}, userId={}", invitationId, userId)
        return WorkspaceInvitationResult.from(invitation)
    }
}
```

```kotlin
// CancelWorkspaceInvitationService.kt — 해당 워크스페이스 ADMIN 누구나 취소 가능
package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.WorkspaceInvitationResult
import com.heymoa.workspace.application.exception.InvitationNotFoundException
import com.heymoa.workspace.application.exception.InvitationNotPendingException
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class CancelWorkspaceInvitationService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val workspaceInvitationRepository: WorkspaceInvitationRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(workspaceId: String, invitationId: String, userId: String): WorkspaceInvitationResult {
        workspaceAccessHandler.requireAdmin(workspaceId, userId)

        val invitation = workspaceInvitationRepository.findByIdForUpdate(invitationId)
            ?: throw InvitationNotFoundException()
        if (invitation.workspaceId != workspaceId) {
            throw InvitationNotFoundException()
        }
        if (invitation.status != WorkspaceInvitationStatus.PENDING) {
            throw InvitationNotPendingException()
        }
        invitation.cancel()

        log.info("워크스페이스 초대 취소: invitationId={}, adminUserId={}", invitationId, userId)
        return WorkspaceInvitationResult.from(invitation)
    }
}
```

- [ ] **Step 4: 통과 확인** — Run: `./gradlew integrationTest --tests "com.heymoa.workspace.application.AcceptWorkspaceInvitationServiceIT"` / Expected: PASS

- [ ] **Step 5: 커밋**

```bash
git add src/main/kotlin/com/heymoa/workspace/application src/test/kotlin/com/heymoa/workspace/application
git commit -m "feat: 초대 수락·거절·취소 서비스 추가"
```

---

### Task 5: 멤버/초대 목록 QueryDao + 조회 서비스

**Files:**
- Create: `src/main/kotlin/com/heymoa/workspace/application/dto/WorkspaceMemberProjection.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/application/dto/WorkspaceInvitationProjection.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/application/WorkspaceMemberQueryDao.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/application/WorkspaceInvitationQueryDao.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/infra/persistence/WorkspaceMemberQueryDaoImpl.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/infra/persistence/WorkspaceInvitationQueryDaoImpl.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/application/GetWorkspaceMembersService.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/application/GetWorkspaceInvitationsService.kt`
- Test: `src/test/kotlin/com/heymoa/workspace/infra/persistence/WorkspaceInvitationQueryDaoImplIT.kt`

**Interfaces:**
- Consumes: `WorkspaceAccessHandler`(기존), Querydsl Q타입(Task 1 이후 `./gradlew kaptKotlin`으로 생성)
- Produces:
  - `WorkspaceMemberProjection(userId, name, email, image: String?, role: WorkspaceMemberRole, joinedAt: Instant)`
  - `WorkspaceInvitationProjection(invitationId, inviteeName, inviteeEmail, inviteeImage: String?, role, inviterName, createdAt: Instant)`
  - `GetWorkspaceMembersService.invoke(workspaceId, userId): List<WorkspaceMemberProjection>` — `requireMember`
  - `GetWorkspaceInvitationsService.invoke(workspaceId, userId): List<WorkspaceInvitationProjection>` — `requireAdmin`, PENDING만

- [ ] **Step 1: Projection DTO 작성** (`@QueryProjection` — 기존 `WorkspaceSummaryProjection` 패턴)

```kotlin
// WorkspaceMemberProjection.kt
package com.heymoa.workspace.application.dto

import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

data class WorkspaceMemberProjection @QueryProjection constructor(
    val userId: String,
    val name: String,
    val email: String,
    val image: String?,
    val role: WorkspaceMemberRole,
    val joinedAt: Instant,
)
```

```kotlin
// WorkspaceInvitationProjection.kt
package com.heymoa.workspace.application.dto

import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

data class WorkspaceInvitationProjection @QueryProjection constructor(
    val invitationId: String,
    val inviteeName: String,
    val inviteeEmail: String,
    val inviteeImage: String?,
    val role: WorkspaceMemberRole,
    val inviterName: String,
    val createdAt: Instant,
)
```

- [ ] **Step 2: 실패하는 QueryDao IT 작성**

```kotlin
package com.heymoa.workspace.infra.persistence

class WorkspaceInvitationQueryDaoImplIT : AbstractIntegrationTest() {
    @Test
    fun `워크스페이스의 PENDING 초대만 최신순으로 조회한다`() {
        // given: 초대 3건 저장 — PENDING 2건(시간차), DECLINED 1건
        // when: workspaceInvitationQueryDao.findPendingByWorkspaceId(workspaceId)
        // then: PENDING 2건만, createdAt DESC 순, invitee/inviter 이름·이메일 매핑 확인
    }

    @Test
    fun `워크스페이스 멤버를 가입순으로 조회한다`() {
        // given: 멤버 2명 (ADMIN, MEMBER)
        // when: workspaceMemberQueryDao.findAllByWorkspaceId(workspaceId)
        // then: 2건, userId/name/email/role/joinedAt 매핑 확인
    }
}
```

- [ ] **Step 3: 실패 확인** — Run: `./gradlew integrationTest --tests "com.heymoa.workspace.infra.persistence.WorkspaceInvitationQueryDaoImplIT"` / Expected: 컴파일 실패

- [ ] **Step 4: QueryDao 구현** (기존 `WorkspaceQueryDaoImpl` 패턴)

```kotlin
// WorkspaceMemberQueryDao.kt
package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.WorkspaceMemberProjection

interface WorkspaceMemberQueryDao {
    fun findAllByWorkspaceId(workspaceId: String): List<WorkspaceMemberProjection>
}
```

```kotlin
// WorkspaceInvitationQueryDao.kt
package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.WorkspaceInvitationProjection

interface WorkspaceInvitationQueryDao {
    fun findPendingByWorkspaceId(workspaceId: String): List<WorkspaceInvitationProjection>
}
```

```kotlin
// WorkspaceMemberQueryDaoImpl.kt
package com.heymoa.workspace.infra.persistence

import com.heymoa.user.domain.QUser.Companion.user
import com.heymoa.workspace.application.WorkspaceMemberQueryDao
import com.heymoa.workspace.application.dto.QWorkspaceMemberProjection
import com.heymoa.workspace.application.dto.WorkspaceMemberProjection
import com.heymoa.workspace.domain.QWorkspaceMember.Companion.workspaceMember
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class WorkspaceMemberQueryDaoImpl(private val queryFactory: JPAQueryFactory) : WorkspaceMemberQueryDao {
    override fun findAllByWorkspaceId(workspaceId: String): List<WorkspaceMemberProjection> =
        queryFactory
            .select(
                QWorkspaceMemberProjection(
                    user.id,
                    user.name,
                    user.email,
                    user.image,
                    workspaceMember.role,
                    workspaceMember.createdAt,
                ),
            )
            .from(workspaceMember)
            .join(user).on(user.id.eq(workspaceMember.userId))
            .where(workspaceMember.workspaceId.eq(workspaceId))
            .orderBy(workspaceMember.createdAt.asc(), workspaceMember.id.asc())
            .fetch()
}
```

```kotlin
// WorkspaceInvitationQueryDaoImpl.kt
package com.heymoa.workspace.infra.persistence

import com.heymoa.user.domain.QUser
import com.heymoa.workspace.application.WorkspaceInvitationQueryDao
import com.heymoa.workspace.application.dto.QWorkspaceInvitationProjection
import com.heymoa.workspace.application.dto.WorkspaceInvitationProjection
import com.heymoa.workspace.domain.QWorkspaceInvitation.Companion.workspaceInvitation
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class WorkspaceInvitationQueryDaoImpl(private val queryFactory: JPAQueryFactory) : WorkspaceInvitationQueryDao {
    override fun findPendingByWorkspaceId(workspaceId: String): List<WorkspaceInvitationProjection> {
        val invitee = QUser("invitee")
        val inviter = QUser("inviter")

        return queryFactory
            .select(
                QWorkspaceInvitationProjection(
                    workspaceInvitation.id,
                    invitee.name,
                    invitee.email,
                    invitee.image,
                    workspaceInvitation.role,
                    inviter.name,
                    workspaceInvitation.createdAt,
                ),
            )
            .from(workspaceInvitation)
            .join(invitee).on(invitee.id.eq(workspaceInvitation.inviteeUserId))
            .join(inviter).on(inviter.id.eq(workspaceInvitation.inviterUserId))
            .where(
                workspaceInvitation.workspaceId.eq(workspaceId),
                workspaceInvitation.status.eq(WorkspaceInvitationStatus.PENDING),
            )
            .orderBy(workspaceInvitation.createdAt.desc(), workspaceInvitation.id.desc())
            .fetch()
    }
}
```

- [ ] **Step 5: 조회 서비스 구현**

```kotlin
// GetWorkspaceMembersService.kt
package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.WorkspaceMemberProjection
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetWorkspaceMembersService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val workspaceMemberQueryDao: WorkspaceMemberQueryDao,
) {
    @Transactional(readOnly = true)
    operator fun invoke(workspaceId: String, userId: String): List<WorkspaceMemberProjection> {
        workspaceAccessHandler.requireMember(workspaceId, userId)
        return workspaceMemberQueryDao.findAllByWorkspaceId(workspaceId)
    }
}
```

```kotlin
// GetWorkspaceInvitationsService.kt
package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.WorkspaceInvitationProjection
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetWorkspaceInvitationsService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val workspaceInvitationQueryDao: WorkspaceInvitationQueryDao,
) {
    @Transactional(readOnly = true)
    operator fun invoke(workspaceId: String, userId: String): List<WorkspaceInvitationProjection> {
        workspaceAccessHandler.requireAdmin(workspaceId, userId)
        return workspaceInvitationQueryDao.findPendingByWorkspaceId(workspaceId)
    }
}
```

- [ ] **Step 6: 통과 확인** — Run: `./gradlew integrationTest --tests "com.heymoa.workspace.infra.persistence.WorkspaceInvitationQueryDaoImplIT"` / Expected: PASS

- [ ] **Step 7: 커밋**

```bash
git add src/main/kotlin/com/heymoa/workspace src/test/kotlin/com/heymoa/workspace
git commit -m "feat: 워크스페이스 멤버·초대 목록 조회 추가"
```

---

### Task 6: 멤버/초대 컨트롤러 + DocsTest

**Files:**
- Modify: `src/main/kotlin/com/heymoa/workspace/presentation/api/WorkspaceMemberController.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/presentation/api/WorkspaceInvitationController.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/presentation/api/dto/WorkspaceMemberResponse.kt` / `WorkspaceMemberListResponse.kt` / `CreateWorkspaceInvitationRequest.kt` / `WorkspaceInvitationResponse.kt` / `WorkspaceInvitationListResponse.kt` / `WorkspaceInvitationActionResponse.kt`
- Test: `src/test/kotlin/com/heymoa/workspace/presentation/api/WorkspaceMemberControllerDocsTest.kt`, `WorkspaceInvitationControllerDocsTest.kt`

**Interfaces:**
- Consumes: Task 3~5의 서비스 시그니처 전부
- Produces: REST 계약 6개 —
  - `GET /v1/workspaces/{workspaceId}/members` → `{ members: [{userId, name, email, image, role, joinedAt}] }`
  - `POST /v1/workspaces/{workspaceId}/invitations` body `{email, role}` → 201 `{invitationId, workspaceId, role, status}`
  - `GET /v1/workspaces/{workspaceId}/invitations` → `{ invitations: [{invitationId, inviteeName, inviteeEmail, inviteeImage, role, inviterName, createdAt}] }`
  - `DELETE /v1/workspaces/{workspaceId}/invitations/{invitationId}` → 200 `{invitationId, status}`
  - `POST /v1/invitations/{invitationId}/accept` → 200 `{invitationId, workspaceId, status}`
  - `POST /v1/invitations/{invitationId}/decline` → 200 `{invitationId, workspaceId, status}`
  - operationId: `getWorkspaceMembers`, `createWorkspaceInvitation`, `getWorkspaceInvitations`, `cancelWorkspaceInvitation`, `acceptWorkspaceInvitation`, `declineWorkspaceInvitation`

- [ ] **Step 0: `src/test/kotlin/com/heymoa/support/docs/AGENTS.md` 정독** (계약 표현·검증 규칙 준수 — 필수 선행)

- [ ] **Step 1: presentation DTO 작성**

```kotlin
// CreateWorkspaceInvitationRequest.kt
package com.heymoa.workspace.presentation.api.dto

import com.heymoa.workspace.domain.WorkspaceMemberRole
import jakarta.validation.constraints.Email
import jakarta.validation.constraints.NotBlank

data class CreateWorkspaceInvitationRequest(
    @field:NotBlank
    @field:Email
    val email: String,
    val role: WorkspaceMemberRole,
)
```

```kotlin
// WorkspaceMemberResponse.kt (+ListResponse)
package com.heymoa.workspace.presentation.api.dto

import com.heymoa.workspace.application.dto.WorkspaceMemberProjection
import com.heymoa.workspace.domain.WorkspaceMemberRole
import java.time.Instant

data class WorkspaceMemberResponse(
    val userId: String,
    val name: String,
    val email: String,
    val image: String?,
    val role: WorkspaceMemberRole,
    val joinedAt: Instant,
) {
    companion object {
        fun from(projection: WorkspaceMemberProjection): WorkspaceMemberResponse = WorkspaceMemberResponse(
            userId = projection.userId,
            name = projection.name,
            email = projection.email,
            image = projection.image,
            role = projection.role,
            joinedAt = projection.joinedAt,
        )
    }
}

data class WorkspaceMemberListResponse(val members: List<WorkspaceMemberResponse>)
```

```kotlin
// WorkspaceInvitationResponse.kt (+ListResponse, ActionResponse)
package com.heymoa.workspace.presentation.api.dto

import com.heymoa.workspace.application.dto.WorkspaceInvitationProjection
import com.heymoa.workspace.application.dto.WorkspaceInvitationResult
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import com.heymoa.workspace.domain.WorkspaceMemberRole
import java.time.Instant

data class WorkspaceInvitationResponse(
    val invitationId: String,
    val inviteeName: String,
    val inviteeEmail: String,
    val inviteeImage: String?,
    val role: WorkspaceMemberRole,
    val inviterName: String,
    val createdAt: Instant,
) {
    companion object {
        fun from(projection: WorkspaceInvitationProjection): WorkspaceInvitationResponse = WorkspaceInvitationResponse(
            invitationId = projection.invitationId,
            inviteeName = projection.inviteeName,
            inviteeEmail = projection.inviteeEmail,
            inviteeImage = projection.inviteeImage,
            role = projection.role,
            inviterName = projection.inviterName,
            createdAt = projection.createdAt,
        )
    }
}

data class WorkspaceInvitationListResponse(val invitations: List<WorkspaceInvitationResponse>)

data class WorkspaceInvitationActionResponse(
    val invitationId: String,
    val workspaceId: String,
    val role: WorkspaceMemberRole,
    val status: WorkspaceInvitationStatus,
) {
    companion object {
        fun from(result: WorkspaceInvitationResult): WorkspaceInvitationActionResponse =
            WorkspaceInvitationActionResponse(
                invitationId = result.invitationId,
                workspaceId = result.workspaceId,
                role = result.role,
                status = result.status,
            )
    }
}
```

- [ ] **Step 2: 컨트롤러 구현** (기존 `WorkspaceController` 패턴 — `@AuthenticationPrincipal`, `AppResponse.success`, path variable `@Size(min=13, max=13)`)

```kotlin
// WorkspaceMemberController.kt (빈 클래스 → 채움)
package com.heymoa.workspace.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.workspace.application.GetWorkspaceMembersService
import com.heymoa.workspace.presentation.api.dto.WorkspaceMemberListResponse
import com.heymoa.workspace.presentation.api.dto.WorkspaceMemberResponse
import jakarta.validation.constraints.Size
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController

@RestController
class WorkspaceMemberController(
    private val getWorkspaceMembersService: GetWorkspaceMembersService,
) {
    @GetMapping("/v1/workspaces/{workspaceId}/members")
    fun getWorkspaceMembers(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) workspaceId: String,
    ): ResponseEntity<AppResponse<WorkspaceMemberListResponse>> {
        val members = getWorkspaceMembersService(workspaceId, principal.userId)
        val response = WorkspaceMemberListResponse(members.map(WorkspaceMemberResponse::from))
        return ResponseEntity.ok(AppResponse.success(response))
    }
}
```

```kotlin
// WorkspaceInvitationController.kt
package com.heymoa.workspace.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.workspace.application.AcceptWorkspaceInvitationService
import com.heymoa.workspace.application.CancelWorkspaceInvitationService
import com.heymoa.workspace.application.CreateWorkspaceInvitationService
import com.heymoa.workspace.application.DeclineWorkspaceInvitationService
import com.heymoa.workspace.application.GetWorkspaceInvitationsService
import com.heymoa.workspace.application.dto.CreateWorkspaceInvitationCommand
import com.heymoa.workspace.presentation.api.dto.CreateWorkspaceInvitationRequest
import com.heymoa.workspace.presentation.api.dto.WorkspaceInvitationActionResponse
import com.heymoa.workspace.presentation.api.dto.WorkspaceInvitationListResponse
import com.heymoa.workspace.presentation.api.dto.WorkspaceInvitationResponse
import jakarta.validation.Valid
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
class WorkspaceInvitationController(
    private val createWorkspaceInvitationService: CreateWorkspaceInvitationService,
    private val getWorkspaceInvitationsService: GetWorkspaceInvitationsService,
    private val cancelWorkspaceInvitationService: CancelWorkspaceInvitationService,
    private val acceptWorkspaceInvitationService: AcceptWorkspaceInvitationService,
    private val declineWorkspaceInvitationService: DeclineWorkspaceInvitationService,
) {
    @PostMapping("/v1/workspaces/{workspaceId}/invitations")
    fun createWorkspaceInvitation(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) workspaceId: String,
        @Valid @RequestBody request: CreateWorkspaceInvitationRequest,
    ): ResponseEntity<AppResponse<WorkspaceInvitationActionResponse>> {
        val result = createWorkspaceInvitationService(
            CreateWorkspaceInvitationCommand(
                workspaceId = workspaceId,
                inviterUserId = principal.userId,
                email = request.email,
                role = request.role,
            ),
        )
        val body = AppResponse.success(WorkspaceInvitationActionResponse.from(result))
        return ResponseEntity.status(HttpStatus.CREATED).body(body)
    }

    @GetMapping("/v1/workspaces/{workspaceId}/invitations")
    fun getWorkspaceInvitations(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) workspaceId: String,
    ): ResponseEntity<AppResponse<WorkspaceInvitationListResponse>> {
        val invitations = getWorkspaceInvitationsService(workspaceId, principal.userId)
        val response = WorkspaceInvitationListResponse(invitations.map(WorkspaceInvitationResponse::from))
        return ResponseEntity.ok(AppResponse.success(response))
    }

    @DeleteMapping("/v1/workspaces/{workspaceId}/invitations/{invitationId}")
    fun cancelWorkspaceInvitation(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) workspaceId: String,
        @PathVariable @Size(min = 13, max = 13) invitationId: String,
    ): ResponseEntity<AppResponse<WorkspaceInvitationActionResponse>> {
        val result = cancelWorkspaceInvitationService(workspaceId, invitationId, principal.userId)
        return ResponseEntity.ok(AppResponse.success(WorkspaceInvitationActionResponse.from(result)))
    }

    @PostMapping("/v1/invitations/{invitationId}/accept")
    fun acceptWorkspaceInvitation(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) invitationId: String,
    ): ResponseEntity<AppResponse<WorkspaceInvitationActionResponse>> {
        val result = acceptWorkspaceInvitationService(invitationId, principal.userId)
        return ResponseEntity.ok(AppResponse.success(WorkspaceInvitationActionResponse.from(result)))
    }

    @PostMapping("/v1/invitations/{invitationId}/decline")
    fun declineWorkspaceInvitation(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) invitationId: String,
    ): ResponseEntity<AppResponse<WorkspaceInvitationActionResponse>> {
        val result = declineWorkspaceInvitationService(invitationId, principal.userId)
        return ResponseEntity.ok(AppResponse.success(WorkspaceInvitationActionResponse.from(result)))
    }
}
```

- [ ] **Step 3: DocsTest 작성** — `@WebMvcTest` 대상 컨트롤러 1개씩, 기존 `WorkspaceControllerDocsTest`의 `@MockkBean`/`document(...)`/`DocsFixtures` 사용법을 그대로 따른다. 문서화할 케이스(전부 작성):
  - `WorkspaceMemberControllerDocsTest`: `getWorkspaceMembers_Success`, `getWorkspaceMembers_Unauthorized`, `getWorkspaceMembers_WorkspaceNotFoundException`(비멤버 — `requireMember`가 404)
  - `WorkspaceInvitationControllerDocsTest`:
    - `createWorkspaceInvitation_Success`(201), `_BadRequest`(email 형식 오류), `_Unauthorized`, `_Forbidden`(=`WorkspaceAccessDeniedException`), `_InviteeNotFoundException`, `_AlreadyWorkspaceMemberException`, `_DuplicatePendingInvitationException`
    - `getWorkspaceInvitations_Success`, `_Unauthorized`
    - `cancelWorkspaceInvitation_Success`, `_InvitationNotFoundException`, `_InvitationNotPendingException`
    - `acceptWorkspaceInvitation_Success`, `_InvitationAccessDeniedException`, `_InvitationNotPendingException`
    - `declineWorkspaceInvitation_Success`
  - 필드 문서화: enum(`role`, `status`) 값, TSID 13자 pattern, required/optional 구분, 실제 example — support/docs AGENTS.md 규칙대로.
- [ ] **Step 4: 통과 확인** — Run: `./gradlew test --tests "com.heymoa.workspace.presentation.api.*DocsTest"` / Expected: PASS
- [ ] **Step 5: 커밋**

```bash
git add src/main/kotlin/com/heymoa/workspace/presentation src/test/kotlin/com/heymoa/workspace/presentation
git commit -m "feat: 멤버 목록·초대 API와 문서화 테스트 추가"
```

---

### Task 7: 알림 조회/읽음 서비스 + 컨트롤러 + DocsTest

**Files:**
- Create: `src/main/kotlin/com/heymoa/notification/application/dto/NotificationProjection.kt`
- Create: `src/main/kotlin/com/heymoa/notification/application/dto/NotificationsResult.kt`
- Create: `src/main/kotlin/com/heymoa/notification/application/exception/NotificationNotFoundException.kt`
- Create: `src/main/kotlin/com/heymoa/notification/application/NotificationQueryDao.kt`
- Create: `src/main/kotlin/com/heymoa/notification/infra/persistence/NotificationQueryDaoImpl.kt`
- Create: `src/main/kotlin/com/heymoa/notification/application/GetNotificationsService.kt`
- Create: `src/main/kotlin/com/heymoa/notification/application/MarkNotificationReadService.kt`
- Create: `src/main/kotlin/com/heymoa/notification/presentation/api/NotificationController.kt`
- Create: `src/main/kotlin/com/heymoa/notification/presentation/api/dto/NotificationResponse.kt` / `NotificationListResponse.kt` / `MarkNotificationReadResponse.kt`
- Modify: `AppErrorType.kt`(`NOTIFICATION_NOT_FOUND` 추가), `GlobalExceptionHandler.kt`(매핑 추가)
- Test: `src/test/kotlin/com/heymoa/notification/application/MarkNotificationReadServiceIT.kt`, `src/test/kotlin/com/heymoa/notification/presentation/api/NotificationControllerDocsTest.kt`

**Interfaces:**
- Consumes: `Notification`/`NotificationRepository`(Task 2), workspace_invitations 테이블(Task 1), `ClockConfig`의 `Clock` 빈
- Produces:
  - `NotificationProjection(notificationId, type: NotificationType, readAt: Instant?, createdAt: Instant, invitationId, invitationStatus: WorkspaceInvitationStatus, role: WorkspaceMemberRole, workspaceId, workspaceName, inviterName)`
  - `GetNotificationsService.invoke(userId): NotificationsResult(items: List<NotificationProjection>, unreadCount: Long)` — 최신순 50개 고정
  - `MarkNotificationReadService.invoke(notificationId, userId): Unit` — 본인 것 아니면 `NotificationNotFoundException`(404)
  - REST: `GET /v1/notifications`(operationId `getNotifications`), `PUT /v1/notifications/{notificationId}/read`(operationId `markNotificationRead`)

- [ ] **Step 1: 실패하는 IT 작성**

```kotlin
package com.heymoa.notification.application

class MarkNotificationReadServiceIT : AbstractIntegrationTest() {
    @Test
    fun `알림을 읽음 처리하면 read_at이 기록된다`() { /* markRead 후 readAt not null */ }

    @Test
    fun `이미 읽은 알림은 read_at을 덮어쓰지 않는다`() { /* 두 번 호출, 첫 readAt 유지 */ }

    @Test
    fun `다른 사용자의 알림은 읽음 처리할 수 없다`() { /* NotificationNotFoundException */ }

    @Test
    fun `알림 목록은 최신순으로 조회되고 unreadCount를 포함한다`() {
        // given: 초대+알림 2건(시간차), 1건 읽음
        // when: getNotificationsService(userId)
        // then: 최신순, unreadCount == 1, invitation join 필드(workspaceName, inviterName, status, role) 매핑 확인
    }
}
```

- [ ] **Step 2: 실패 확인** — Run: `./gradlew integrationTest --tests "com.heymoa.notification.application.MarkNotificationReadServiceIT"` / Expected: 컴파일 실패

- [ ] **Step 3: 구현**

`NotificationProjection.kt`:

```kotlin
package com.heymoa.notification.application.dto

import com.heymoa.notification.domain.NotificationType
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

data class NotificationProjection @QueryProjection constructor(
    val notificationId: String,
    val type: NotificationType,
    val readAt: Instant?,
    val createdAt: Instant,
    val invitationId: String,
    val invitationStatus: WorkspaceInvitationStatus,
    val role: WorkspaceMemberRole,
    val workspaceId: String,
    val workspaceName: String,
    val inviterName: String,
)
```

`NotificationsResult.kt`:

```kotlin
package com.heymoa.notification.application.dto

data class NotificationsResult(
    val items: List<NotificationProjection>,
    val unreadCount: Long,
)
```

`NotificationQueryDao.kt` + Impl (초대 알림은 invitation·workspace·inviter join — `type = WORKSPACE_INVITATION`이고 `resourceId = workspaceInvitation.id`):

```kotlin
package com.heymoa.notification.application

import com.heymoa.notification.application.dto.NotificationProjection

interface NotificationQueryDao {
    fun findRecentByUserId(userId: String, limit: Long): List<NotificationProjection>

    fun countUnreadByUserId(userId: String): Long
}
```

```kotlin
package com.heymoa.notification.infra.persistence

import com.heymoa.notification.application.NotificationQueryDao
import com.heymoa.notification.application.dto.NotificationProjection
import com.heymoa.notification.application.dto.QNotificationProjection
import com.heymoa.notification.domain.QNotification.Companion.notification
import com.heymoa.user.domain.QUser
import com.heymoa.workspace.domain.QWorkspace.Companion.workspace
import com.heymoa.workspace.domain.QWorkspaceInvitation.Companion.workspaceInvitation
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class NotificationQueryDaoImpl(private val queryFactory: JPAQueryFactory) : NotificationQueryDao {
    override fun findRecentByUserId(userId: String, limit: Long): List<NotificationProjection> {
        val inviter = QUser("inviter")

        return queryFactory
            .select(
                QNotificationProjection(
                    notification.id,
                    notification.type,
                    notification.readAt,
                    notification.createdAt,
                    workspaceInvitation.id,
                    workspaceInvitation.status,
                    workspaceInvitation.role,
                    workspace.id,
                    workspace.name,
                    inviter.name,
                ),
            )
            .from(notification)
            .join(workspaceInvitation).on(workspaceInvitation.id.eq(notification.resourceId))
            .join(workspace).on(workspace.id.eq(workspaceInvitation.workspaceId))
            .join(inviter).on(inviter.id.eq(workspaceInvitation.inviterUserId))
            .where(notification.userId.eq(userId))
            .orderBy(notification.createdAt.desc(), notification.id.desc())
            .limit(limit)
            .fetch()
    }

    override fun countUnreadByUserId(userId: String): Long =
        queryFactory
            .select(notification.count())
            .from(notification)
            .where(notification.userId.eq(userId), notification.readAt.isNull)
            .fetchOne() ?: 0L
}
```

서비스 2개:

```kotlin
// GetNotificationsService.kt
package com.heymoa.notification.application

import com.heymoa.notification.application.dto.NotificationsResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetNotificationsService(private val notificationQueryDao: NotificationQueryDao) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String): NotificationsResult = NotificationsResult(
        items = notificationQueryDao.findRecentByUserId(userId, RECENT_LIMIT),
        unreadCount = notificationQueryDao.countUnreadByUserId(userId),
    )

    companion object {
        // ponytail: 최근 50개 고정, cursor 페이지네이션은 알림 양이 문제되면 추가
        private const val RECENT_LIMIT = 50L
    }
}
```

```kotlin
// MarkNotificationReadService.kt
package com.heymoa.notification.application

import com.heymoa.notification.application.exception.NotificationNotFoundException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class MarkNotificationReadService(
    private val notificationRepository: NotificationRepository,
    private val clock: Clock,
) {
    @Transactional
    operator fun invoke(notificationId: String, userId: String) {
        val notification = notificationRepository.findById(notificationId)
            ?: throw NotificationNotFoundException()
        if (notification.userId != userId) {
            throw NotificationNotFoundException()
        }
        notification.markRead(clock.instant())
    }
}
```

`NotificationNotFoundException.kt`(기존 예외 패턴), `AppErrorType`에 `NOTIFICATION_NOT_FOUND(HttpStatus.NOT_FOUND, "알림을 찾을 수 없습니다.")` 추가, `GlobalExceptionHandler` 매핑 추가.

컨트롤러 + DTO:

```kotlin
// NotificationResponse.kt (+List, +MarkRead)
package com.heymoa.notification.presentation.api.dto

import com.heymoa.notification.application.dto.NotificationProjection
import com.heymoa.notification.application.dto.NotificationsResult
import com.heymoa.notification.domain.NotificationType
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import com.heymoa.workspace.domain.WorkspaceMemberRole
import java.time.Instant

data class NotificationInvitationResponse(
    val invitationId: String,
    val status: WorkspaceInvitationStatus,
    val role: WorkspaceMemberRole,
    val workspaceId: String,
    val workspaceName: String,
    val inviterName: String,
)

data class NotificationResponse(
    val notificationId: String,
    val type: NotificationType,
    val readAt: Instant?,
    val createdAt: Instant,
    val invitation: NotificationInvitationResponse,
) {
    companion object {
        fun from(projection: NotificationProjection): NotificationResponse = NotificationResponse(
            notificationId = projection.notificationId,
            type = projection.type,
            readAt = projection.readAt,
            createdAt = projection.createdAt,
            invitation = NotificationInvitationResponse(
                invitationId = projection.invitationId,
                status = projection.invitationStatus,
                role = projection.role,
                workspaceId = projection.workspaceId,
                workspaceName = projection.workspaceName,
                inviterName = projection.inviterName,
            ),
        )
    }
}

data class NotificationListResponse(
    val notifications: List<NotificationResponse>,
    val unreadCount: Long,
) {
    companion object {
        fun from(result: NotificationsResult): NotificationListResponse = NotificationListResponse(
            notifications = result.items.map(NotificationResponse::from),
            unreadCount = result.unreadCount,
        )
    }
}

data class MarkNotificationReadResponse(val notificationId: String)
```

```kotlin
// NotificationController.kt
package com.heymoa.notification.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.notification.application.GetNotificationsService
import com.heymoa.notification.application.MarkNotificationReadService
import com.heymoa.notification.presentation.api.dto.MarkNotificationReadResponse
import com.heymoa.notification.presentation.api.dto.NotificationListResponse
import jakarta.validation.constraints.Size
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RestController

@RestController
class NotificationController(
    private val getNotificationsService: GetNotificationsService,
    private val markNotificationReadService: MarkNotificationReadService,
) {
    @GetMapping("/v1/notifications")
    fun getNotifications(
        @AuthenticationPrincipal principal: UserPrincipal,
    ): ResponseEntity<AppResponse<NotificationListResponse>> {
        val result = getNotificationsService(principal.userId)
        return ResponseEntity.ok(AppResponse.success(NotificationListResponse.from(result)))
    }

    @PutMapping("/v1/notifications/{notificationId}/read")
    fun markNotificationRead(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) notificationId: String,
    ): ResponseEntity<AppResponse<MarkNotificationReadResponse>> {
        markNotificationReadService(notificationId, principal.userId)
        return ResponseEntity.ok(AppResponse.success(MarkNotificationReadResponse(notificationId)))
    }
}
```

- [ ] **Step 4: IT 통과 확인** — Run: `./gradlew integrationTest --tests "com.heymoa.notification.application.MarkNotificationReadServiceIT"` / Expected: PASS
- [ ] **Step 5: `NotificationControllerDocsTest` 작성** — 케이스: `getNotifications_Success`, `getNotifications_Unauthorized`, `markNotificationRead_Success`, `markNotificationRead_NotificationNotFoundException`. 기존 DocsTest 패턴 + support/docs AGENTS.md 규칙 준수.
- [ ] **Step 6: 통과 확인** — Run: `./gradlew test --tests "com.heymoa.notification.presentation.api.NotificationControllerDocsTest"` / Expected: PASS
- [ ] **Step 7: 커밋**

```bash
git add src/main/kotlin/com/heymoa/notification src/test/kotlin/com/heymoa/notification src/main/kotlin/com/heymoa/common
git commit -m "feat: 인앱 알림 조회·읽음 API 추가"
```

---

### Task 8: E2E + openapi3 산출

**Files:**
- Test: `src/test/kotlin/com/heymoa/workspace/presentation/api/WorkspaceInvitationControllerE2eTest.kt`

**Interfaces:**
- Consumes: Task 1~7 전부
- Produces: `build/api-spec/openapi3.yml` (Task 9의 입력)

- [ ] **Step 1: E2E 작성** (`AbstractE2eTest` 확장, 기존 `WorkspaceControllerE2eTest` 픽스처/인증 방식 그대로):

```kotlin
package com.heymoa.workspace.presentation.api

class WorkspaceInvitationControllerE2eTest : AbstractE2eTest() {
    @Test
    fun `초대 생성부터 수락까지 핵심 플로우가 동작한다`() {
        // 1. admin으로 POST /v1/workspaces/{id}/invitations {email: invitee, role: MEMBER} → 201
        // 2. invitee로 GET /v1/notifications → 초대 알림 1건, unreadCount 1, invitation.status PENDING
        // 3. invitee로 PUT /v1/notifications/{nid}/read → 200
        // 4. invitee로 POST /v1/invitations/{iid}/accept → 200, status ACCEPTED
        // 5. admin으로 GET /v1/workspaces/{id}/members → invitee 포함 2명
        // 6. admin으로 GET /v1/workspaces/{id}/invitations → 빈 목록
    }
}
```

- [ ] **Step 2: 실행** — Run: `./gradlew e2eTest --tests "com.heymoa.workspace.presentation.api.WorkspaceInvitationControllerE2eTest"` / Expected: PASS
- [ ] **Step 3: 전체 테스트 + openapi 산출** — Run: `./gradlew build openapi3` / Expected: BUILD SUCCESSFUL, `build/api-spec/openapi3.yml`에 신규 8개 operation 포함 (`grep -c "operationId" build/api-spec/openapi3.yml`로 확인)
- [ ] **Step 4: 커밋** (openapi 산출물은 Git에 커밋하지 않음 — 저장소 규칙)

```bash
git add src/test/kotlin/com/heymoa/workspace/presentation
git commit -m "test: 워크스페이스 초대 E2E 플로우 추가"
```

---

### Task 9: [web] 계약 갱신 — orval + MSW 목

**Files (heymoa-web):**
- Modify: `openapi3.yml` (서버 산출물 복사)
- Create: `lib/api/generated/notifications/**`, `lib/api/generated/{workspaces 갱신}` (orval 자동 생성)
- Modify: `lib/mocks/handlers.ts` (+필요시 `lib/mocks/rest-handlers.ts` 패턴 확인 후 그쪽에)

**Interfaces:**
- Consumes: 서버 `build/api-spec/openapi3.yml`(Task 8)
- Produces: 훅 — `useGetWorkspaceMembers`, `useCreateWorkspaceInvitation`, `useGetWorkspaceInvitations`, `useCancelWorkspaceInvitation`, `useAcceptWorkspaceInvitation`, `useDeclineWorkspaceInvitation`, `useGetNotifications`, `useMarkNotificationRead` (+ 대응 MSW mock handler 함수)

- [ ] **Step 1: 브랜치 생성** — `cd ../heymoa-web && git checkout -b feature/workspace-invitation-mvp`
- [ ] **Step 2: 계약 복사 + 생성** — Run:

```bash
cp ../heymoa-server/build/api-spec/openapi3.yml ./openapi3.yml
pnpm orval
```

Expected: `lib/api/generated/`에 notifications 디렉토리와 초대/멤버 훅 생성

- [ ] **Step 3: MSW 목 추가** — `lib/mocks/handlers.ts`(기존 `rest-handlers.ts` 구조 확인 후 같은 위치)에 명시적 override로 8개 핸들러 추가. 전부 `success: true`, faker 기본값 금지. 목 데이터 예:

```ts
getGetNotificationsMockHandler({
  success: true,
  data: {
    notifications: [
      {
        notificationId: "0HZXNOTIF0001",
        type: "WORKSPACE_INVITATION",
        readAt: null,
        createdAt: "2026-07-21T09:00:00Z",
        invitation: {
          invitationId: "0HZXINVIT0001",
          status: "PENDING",
          role: "MEMBER",
          workspaceId: "0HZXWORKSP001",
          workspaceName: "목 워크스페이스",
          inviterName: "테스트 어드민",
        },
      },
    ],
    unreadCount: 1,
  },
  error: null,
}),
```

나머지 7개도 동일 형태(멤버 2명, PENDING 초대 1건, 액션 응답은 대응 status)로 작성.

- [ ] **Step 4: 검증** — Run: `pnpm test:run && pnpm lint && pnpm build` / Expected: PASS (기존 contract test가 신규 스키마로 깨지면 이 태스크에서 함께 수정)
- [ ] **Step 5: 커밋**

```bash
git add openapi3.yml lib/api/generated lib/mocks
git commit -m "feat: 초대·알림 API 계약 갱신 및 목 추가"
```

---

### Task 10: [web] 알림 벨 (수락/거절 인라인)

**Files (heymoa-web):**
- Create: `components/notification/notification-bell.tsx`
- Modify: `components/workspace/workspace-toolbar.tsx` (툴바 우측에 벨 추가)
- Test: `components/notification/notification-bell.test.tsx`

**Interfaces:**
- Consumes: Task 9 훅, `DropdownMenu`/`Button`/`Badge`(기존 ui), `sonner` toast
- Produces: `<NotificationBell />` — props 없음(자체 쿼리)

- [ ] **Step 1: 실패하는 테스트 작성** (기존 컴포넌트 테스트 패턴 — vitest + testing-library + MSW):

```tsx
// notification-bell.test.tsx 핵심 케이스
// 1. "안읽음 개수가 배지로 보인다" — unreadCount 1 → 배지 "1"
// 2. "PENDING 초대 알림에 수락/거절 버튼이 보인다"
// 3. "수락 클릭 시 accept mutation 호출 후 notifications를 다시 불러온다"
// 4. "PENDING이 아닌 알림은 상태 라벨을 보여준다" — CANCELED → "취소된 초대"
```

각 케이스는 MSW override(`server.use(...)`)로 응답을 조작해 실제 코드로 작성.

- [ ] **Step 2: 실패 확인** — Run: `pnpm vitest run components/notification` / Expected: FAIL
- [ ] **Step 3: 구현**

```tsx
// notification-bell.tsx — 핵심 구조 (스타일은 DESIGN.md의 --el-* 토큰, 카드/필 규칙 준수)
"use client";

import { Bell } from "lucide-react";
import { toast } from "sonner";
import { useQueryClient } from "@tanstack/react-query";
import {
  useGetNotifications,
  useMarkNotificationRead,
  getGetNotificationsQueryKey,
} from "@/lib/api/generated/notifications/notifications";
import {
  useAcceptWorkspaceInvitation,
  useDeclineWorkspaceInvitation,
  getGetWorkspacesQueryKey,
} from "@/lib/api/generated/workspaces/workspaces";
// DropdownMenu, Button, Badge import

const STATUS_LABELS: Record<string, string> = {
  ACCEPTED: "수락한 초대",
  DECLINED: "거절한 초대",
  CANCELED: "취소된 초대",
};

export function NotificationBell() {
  const queryClient = useQueryClient();
  const notificationsQuery = useGetNotifications();
  const data =
    notificationsQuery.data?.status === 200 ? notificationsQuery.data.data.data : undefined;

  const invalidate = () => {
    void queryClient.invalidateQueries({ queryKey: getGetNotificationsQueryKey() });
    void queryClient.invalidateQueries({ queryKey: getGetWorkspacesQueryKey() });
  };

  const markRead = useMarkNotificationRead();
  const accept = useAcceptWorkspaceInvitation({
    mutation: {
      onSuccess: () => {
        toast.success("워크스페이스에 참여했습니다.");
        invalidate();
      },
      onError: () => {
        toast.error("처리할 수 없는 초대입니다.");
        invalidate();
      },
    },
  });
  const decline = useDeclineWorkspaceInvitation({
    mutation: { onSuccess: invalidate, onError: invalidate },
  });

  const handleAction = (notificationId: string, invitationId: string, action: "accept" | "decline") => {
    markRead.mutate({ notificationId });
    if (action === "accept") accept.mutate({ invitationId });
    else decline.mutate({ invitationId });
  };

  // 렌더: DropdownMenuTrigger = Bell 아이콘 Button + unreadCount 배지 (0이면 배지 숨김)
  // DropdownMenuContent = notifications.map — type === "WORKSPACE_INVITATION"이면:
  //   invitation.status === "PENDING" → "{inviterName}님이 {workspaceName}에 초대했습니다"
  //     + [수락](loading=accept.isPending) [거절](loading=decline.isPending) 버튼
  //   그 외 → 같은 문구 + STATUS_LABELS[invitation.status] 라벨
  // readAt == null 항목은 강조 표시(굵기/점 표시), 목록 비어있으면 "알림이 없습니다"
}
```

주석 처리된 렌더 구조를 실제 JSX로 작성한다. orval 훅의 정확한 파라미터 형태(경로 파라미터 객체 등)는 생성물을 열어 확인 후 맞춘다.

`workspace-toolbar.tsx` 수정 — 상단 바 `<div className="flex min-h-14 ...">` 끝에 추가:

```tsx
import { NotificationBell } from "@/components/notification/notification-bell";
// ...
          <NotificationBell />
```

- [ ] **Step 4: 통과 확인** — Run: `pnpm vitest run components/notification components/workspace` / Expected: PASS
- [ ] **Step 5: 커밋**

```bash
git add components/notification components/workspace/workspace-toolbar.tsx
git commit -m "feat: 알림 벨과 초대 수락·거절 인라인 처리 추가"
```

---

### Task 11: [web] 설정 다이얼로그 멤버 탭 + 최종 검증

**Files (heymoa-web):**
- Create: `components/settings/members-settings.tsx`
- Modify: `components/settings/settings-dialog.tsx`
- Test: `components/settings/members-settings.test.tsx`

**Interfaces:**
- Consumes: Task 9 훅, `useGetCurrentUserInfo`(기존 users 생성 훅), 기존 settings 폼 스타일
- Produces: `<MembersSettings workspaceId={string} />`, `SettingsSection`에 `"members"` 추가

- [ ] **Step 1: 실패하는 테스트 작성**

```tsx
// members-settings.test.tsx 핵심 케이스
// 1. "멤버 목록이 이름·이메일·역할과 함께 보인다"
// 2. "ADMIN이면 초대 폼과 대기 중 초대 목록이 보인다"
// 3. "MEMBER면 초대 폼이 보이지 않는다" — 멤버 목록 mock에서 내 role을 MEMBER로
// 4. "이메일 초대 제출 시 create mutation이 호출되고 초대 목록을 다시 불러온다"
// 5. "초대 실패(409) 시 에러 메시지가 보인다"
// 6. "대기 초대의 취소 버튼이 cancel mutation을 호출한다"
```

- [ ] **Step 2: 실패 확인** — Run: `pnpm vitest run components/settings/members-settings.test.tsx` / Expected: FAIL
- [ ] **Step 3: 구현**

`members-settings.tsx` 핵심 구조 (스타일은 기존 `workspace-settings-form.tsx` 패턴 준수):

```tsx
"use client";

import { useState } from "react";
import { useQueryClient } from "@tanstack/react-query";
import { useGetCurrentUserInfo } from "@/lib/api/generated/users/users";
import {
  useGetWorkspaceMembers,
  useGetWorkspaceInvitations,
  useCreateWorkspaceInvitation,
  useCancelWorkspaceInvitation,
  getGetWorkspaceInvitationsQueryKey,
} from "@/lib/api/generated/workspaces/workspaces";
// Button, Input, Avatar, Badge 등 기존 ui import

export function MembersSettings({ workspaceId }: { workspaceId: string }) {
  const [email, setEmail] = useState("");
  const [role, setRole] = useState<"ADMIN" | "MEMBER">("MEMBER");
  const [errorMessage, setErrorMessage] = useState<string | null>(null);
  const queryClient = useQueryClient();

  const me = useGetCurrentUserInfo(); // userId 추출
  const membersQuery = useGetWorkspaceMembers(workspaceId);
  // members에서 내 userId로 내 role 판별
  // const isAdmin = members?.find((m) => m.userId === myId)?.role === "ADMIN";

  const invitationsQuery = useGetWorkspaceInvitations(workspaceId, {
    query: { enabled: /* isAdmin */ false },
  });

  const invalidateInvitations = () =>
    void queryClient.invalidateQueries({ queryKey: getGetWorkspaceInvitationsQueryKey(workspaceId) });

  const createInvitation = useCreateWorkspaceInvitation({
    mutation: {
      onSuccess: () => {
        setEmail("");
        setErrorMessage(null);
        invalidateInvitations();
      },
      onError: () => setErrorMessage("초대할 수 없습니다. 이메일과 멤버 여부를 확인해 주세요."),
    },
  });
  const cancelInvitation = useCancelWorkspaceInvitation({
    mutation: { onSuccess: invalidateInvitations },
  });

  // 렌더:
  // 1) "멤버" 섹션 — 목록: Avatar + name + email + role Badge + joinedAt(lib/format/date.ts)
  // 2) isAdmin일 때 "초대" 섹션 — email Input + role 선택(MEMBER/ADMIN) + 초대 Button(loading)
  //    + errorMessage 표시 (서버 에러 응답의 error.message가 있으면 그것을 우선 표시)
  // 3) isAdmin일 때 "대기 중인 초대" 섹션 — inviteeName/email + role + 취소 Button
}
```

주석 처리된 부분을 실제 코드로 작성한다. 서버 에러 메시지는 `AppErrorBody` 스키마(`error.message`)에서 읽는다 — orval 생성 타입 확인 후 매핑.

`settings-dialog.tsx` 수정:

```tsx
// SettingsSection 확장
export type SettingsSection = "account" | "workspace" | "members";

// nav에 버튼 추가 (Users 아이콘 — lucide-react)
<Button
  type="button"
  variant={section === "members" ? "secondary" : "ghost"}
  onClick={() => setSection("members")}
  className="h-10 justify-start rounded-xl px-3"
>
  <Users />
  멤버
</Button>

// 콘텐츠 분기 — 기존 삼항을 조건 렌더로 변경
{section === "account" ? (
  <AccountSettingsForm />
) : section === "workspace" ? (
  <WorkspaceSettingsForm workspaceId={workspaceId} />
) : (
  <MembersSettings workspaceId={workspaceId} />
)}
```

- [ ] **Step 4: 통과 확인** — Run: `pnpm vitest run components/settings` / Expected: PASS (기존 settings-dialog 테스트 깨지면 함께 수정)
- [ ] **Step 5: 최종 검증** — Run: `pnpm test:run && pnpm lint && pnpm build` / Expected: 전부 PASS. 서버도 `./gradlew build` 최종 확인.
- [ ] **Step 6: 커밋**

```bash
git add components/settings
git commit -m "feat: 설정 다이얼로그에 멤버 관리 탭 추가"
```
