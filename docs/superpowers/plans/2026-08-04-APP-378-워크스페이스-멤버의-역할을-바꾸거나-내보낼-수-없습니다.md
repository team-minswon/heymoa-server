# 워크스페이스 멤버 역할 변경·추방·나가기 구현 계획

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 워크스페이스 ADMIN이 멤버의 역할을 바꾸고 내보낼 수 있게 하고, 멤버 누구나 스스로 나갈 수 있게 한다. 그 과정에서 워크스페이스에 ADMIN이 0명이 되는 상태를 원천 차단한다.

**Architecture:** 엔드포인트 3개(`PATCH .../members/{userId}`, `DELETE .../members/{userId}`, `DELETE .../members/me`)가 서비스 3개로 갈리고, 셋이 공유하는 "ADMIN 최소 1명" 불변식은 `WorkspaceMemberChangeHandler` 하나에 모은다. 그 불변식은 행 사이의 조건이라 DB 제약으로 표현할 수 없으므로 **`workspaces` 행에 비관적 락**을 걸어 워크스페이스 단위로 직렬화한다. `OWNER` 역할은 만들지 않는다.

**Tech Stack:** Kotlin 2.3 · Spring Boot 3.5 · JPA/Querydsl · PostgreSQL 18 (Testcontainers) · JUnit 5 + Kotest + AssertJ + MockK · Spring REST Docs(restdocs-api-spec) — 웹은 Next.js 16 + TanStack Query + Orval + MSW + vitest.

설계 원본: `docs/superpowers/specs/2026-08-04-app-378-workspace-member-management-design.md`
이슈: [APP-378](https://linear.app/minswon/issue/APP-378) → 서브 [APP-379](https://linear.app/minswon/issue/APP-379)(서버) · [APP-380](https://linear.app/minswon/issue/APP-380)(웹 관리) · [APP-381](https://linear.app/minswon/issue/APP-381)(웹 나가기)

## Global Constraints

- **게이트는 로컬뿐이다.** 서버는 `./gradlew spotlessCheck build`, 웹은 `pnpm test:run && pnpm lint && pnpm typecheck && pnpm build && pnpm test:e2e`. CI는 2026-08-01부터 중단이라 안 돌리면 아무도 안 잡아준다
- **커밋 제목** — 서버는 conventional prefix + 한글 요약(`feat: 멤버 역할 변경 서비스 추가`), 웹은 `[APP-N] 제목`. 서버 PR 제목만 `[APP-N] 제목`
- **`Co-Authored-By` 트레일러를 넣지 않는다**
- **push·PR·Linear 상태 변경은 사용자 확인 뒤에 한다**
- **테스트 이름은 전부 한글 backtick 메서드명이다.** `@DisplayName`을 쓰지 않는다
- **마이그레이션이 없다.** 컬럼도 인덱스도 안 바뀐다. `V` 번호를 새로 잡지 않는다
- 로그는 SLF4J 플레이스홀더 + `key={}` 쌍. 수신자·이름 원문 같은 사용자 콘텐츠를 남기지 않는다
- `build/api-spec/openapi3.yml`을 커밋하지 않는다
- 서버 작업은 `.worktrees/app-379`, 웹은 각 레포의 `.worktrees/app-380`·`.worktrees/app-381`에서 한다

## 파일 구조

**heymoa-server — 새로 만드는 것**

| 경로 | 책임 |
|---|---|
| `src/main/kotlin/com/heymoa/workspace/application/WorkspaceMemberChangeHandler.kt` | 락 획득 · ADMIN 잔존 검사 · 기본 워크스페이스 재지정. 세 서비스가 공유 |
| `.../application/ChangeWorkspaceMemberRoleService.kt` | 역할 변경 유스케이스 |
| `.../application/RemoveWorkspaceMemberService.kt` | 추방 유스케이스 |
| `.../application/LeaveWorkspaceService.kt` | 나가기 유스케이스 |
| `.../application/exception/WorkspaceMemberNotFoundException.kt` | 404 |
| `.../application/exception/LastWorkspaceAdminException.kt` | 409 |
| `.../presentation/api/dto/ChangeWorkspaceMemberRoleRequest.kt` | PATCH 요청 DTO |
| `src/test/.../workspace/domain/WorkspaceMemberTest.kt` | 도메인 단위 |
| `src/test/.../workspace/application/WorkspaceMemberChangeIT.kt` | 서비스 3종 통합 |
| `src/test/.../workspace/application/WorkspaceMemberConcurrencyIT.kt` | 동시 강등 레이스 |
| `src/test/.../acceptance/WorkspaceMembershipAcceptanceTest.kt` | 소유권 이전 흐름 |

**heymoa-server — 고치는 것**

| 경로 | 무엇 |
|---|---|
| `.../workspace/domain/WorkspaceMember.kt` | `role`을 `var ... protected set` + `changeRole` |
| `.../workspace/application/WorkspaceRepository.kt` · `infra/persistence/WorkspaceRepositoryImpl.kt` · `WorkspaceJpaRepository.kt` | `findByIdForUpdate` |
| `.../workspace/application/WorkspaceMemberRepository.kt` · `infra/persistence/WorkspaceMemberRepositoryImpl.kt` · `WorkspaceMemberJpaRepository.kt` | `delete` · `countByWorkspaceIdAndRole` · `findOldestOtherMembership` |
| `.../common/presentation/api/response/AppErrorType.kt` | 2종 추가 |
| `.../common/presentation/api/GlobalExceptionHandler.kt` | 2종 매핑 |
| `.../workspace/presentation/api/WorkspaceMemberController.kt` | 엔드포인트 3개 |
| `src/test/.../workspace/presentation/api/WorkspaceMemberControllerDocsTest.kt` | 계약 스니펫 |
| `src/test/.../support/acceptance/WorkspaceSteps.kt` | 인수 단계 추가 |

**heymoa-web — 고치는 것**

| 경로 | 무엇 |
|---|---|
| `openapi3.yml` · `lib/api/generated/**` | 계약 미러 + `pnpm orval` 산출물 |
| `lib/mocks/db.ts` · `lib/mocks/rest-handlers.ts` | 역할 변경·추방·나가기 목 |
| `components/settings/members-settings.tsx` | 역할 드롭다운 · 추방 · 나가기 |
| `components/settings/members-settings.test.tsx` | vitest |

---

# Phase A — 서버 (APP-379)

### Task 1: `WorkspaceMember.role`을 바꿀 수 있게 연다

**Files:**
- Create: `src/test/kotlin/com/heymoa/workspace/domain/WorkspaceMemberTest.kt`
- Modify: `src/main/kotlin/com/heymoa/workspace/domain/WorkspaceMember.kt:19-21`

**Interfaces:**
- Consumes: 없음 (첫 태스크)
- Produces: `WorkspaceMember.changeRole(role: WorkspaceMemberRole)` — 반환 없음. `WorkspaceMember.role`이 `var`(setter는 `protected`)

- [ ] **Step 1: 실패하는 테스트를 쓴다**

`src/test/kotlin/com/heymoa/workspace/domain/WorkspaceMemberTest.kt`:

```kotlin
package com.heymoa.workspace.domain

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.reflect.KMutableProperty1
import kotlin.reflect.KVisibility
import kotlin.reflect.full.memberProperties

private const val WORKSPACE_ID = "0HZX2K7M9Q4AB"
private const val USER_ID = "0HZUSER0001AB"

class WorkspaceMemberTest :
    DescribeSpec({
        describe("워크스페이스 멤버는") {
            it("역할을 바꾼다") {
                val member = WorkspaceMember(WORKSPACE_ID, USER_ID, WorkspaceMemberRole.MEMBER)

                member.changeRole(WorkspaceMemberRole.ADMIN)

                member.role shouldBe WorkspaceMemberRole.ADMIN
            }

            it("같은 역할로 바꿔도 그대로 둔다") {
                val member = WorkspaceMember(WORKSPACE_ID, USER_ID, WorkspaceMemberRole.ADMIN)

                member.changeRole(WorkspaceMemberRole.ADMIN)

                member.role shouldBe WorkspaceMemberRole.ADMIN
            }

            it("역할은 외부에서 직접 변경할 수 없다") {
                val roleProperty = WorkspaceMember::class.memberProperties
                    .single { it.name == "role" }
                    .shouldBeInstanceOf<KMutableProperty1<*, *>>()

                roleProperty.setter.visibility shouldBe KVisibility.PROTECTED
            }
        }
    })
```

- [ ] **Step 2: 실패를 확인한다**

Run: `./gradlew test --tests 'com.heymoa.workspace.domain.WorkspaceMemberTest'`
Expected: FAIL — `Unresolved reference: changeRole`

- [ ] **Step 3: 도메인을 고친다**

`WorkspaceMember.kt`의 `role` 프로퍼티를 이렇게 바꾼다. 생성자 파라미터에서 `val`을 떼고 본문 프로퍼티로 올린다.

```kotlin
@Entity
@Table(name = "workspace_members")
class WorkspaceMember(
    @Column(length = 13, nullable = false)
    val workspaceId: String,
    @Column(length = 13, nullable = false)
    val userId: String,
    role: WorkspaceMemberRole,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    var role: WorkspaceMemberRole = role
        protected set

    /** 역할 변경의 유일한 입구. 마지막 ADMIN 판정은 행 사이의 조건이라 여기가 아니라 핸들러가 본다. */
    fun changeRole(role: WorkspaceMemberRole) {
        this.role = role
    }
}
```

- [ ] **Step 4: 통과를 확인한다**

Run: `./gradlew test --tests 'com.heymoa.workspace.domain.WorkspaceMemberTest'`
Expected: PASS (3개)

- [ ] **Step 5: 기존 호출부가 안 깨졌는지 본다**

Run: `./gradlew spotlessCheck build`
Expected: BUILD SUCCESSFUL. `WorkspaceMember(workspaceId, userId, role)` 호출은 이름 있는 인자든 위치 인자든 그대로 동작한다

- [ ] **Step 6: 커밋**

```bash
git add src/main/kotlin/com/heymoa/workspace/domain/WorkspaceMember.kt src/test/kotlin/com/heymoa/workspace/domain/WorkspaceMemberTest.kt
git commit -m "feat: 워크스페이스 멤버 역할 변경 도메인 메서드 추가"
```

---

### Task 2: 불변식 기계 — 리포지토리·예외·핸들러

**Files:**
- Create: `src/main/kotlin/com/heymoa/workspace/application/WorkspaceMemberChangeHandler.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/application/exception/WorkspaceMemberNotFoundException.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/application/exception/LastWorkspaceAdminException.kt`
- Modify: `src/main/kotlin/com/heymoa/workspace/application/WorkspaceRepository.kt`
- Modify: `src/main/kotlin/com/heymoa/workspace/application/WorkspaceMemberRepository.kt`
- Modify: `src/main/kotlin/com/heymoa/workspace/infra/persistence/WorkspaceRepositoryImpl.kt`
- Modify: `src/main/kotlin/com/heymoa/workspace/infra/persistence/WorkspaceMemberRepositoryImpl.kt`
- Modify: `src/main/kotlin/com/heymoa/workspace/infra/persistence/WorkspaceJpaRepository.kt`
- Modify: `src/main/kotlin/com/heymoa/workspace/infra/persistence/WorkspaceMemberJpaRepository.kt`
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/response/AppErrorType.kt:24`
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/GlobalExceptionHandler.kt:69`

**Interfaces:**
- Consumes: Task 1의 `WorkspaceMember.role`(가변)
- Produces:
  - `WorkspaceMemberChangeHandler.lock(workspaceId: String)` — 반환 없음, 워크스페이스가 없으면 `WorkspaceNotFoundException`
  - `WorkspaceMemberChangeHandler.requireAdminRemains(member: WorkspaceMember)` — 반환 없음, 마지막 ADMIN이면 `LastWorkspaceAdminException`. **역할 변경 전에 부른다** — 첫 줄 가드가 `member.role`을 보는데 `changeRole()`이 그 값을 즉시 바꾸므로, 변경 뒤에 부르면 가드가 통과해 **검사가 조용히 건너뛰어진다**
  - `WorkspaceMemberChangeHandler.repointDefaultWorkspace(userId: String, leftWorkspaceId: String)` — 반환 없음
  - `WorkspaceRepository.findByIdForUpdate(id: String): Workspace?`
  - `WorkspaceMemberRepository.delete(workspaceMember: WorkspaceMember)`
  - `WorkspaceMemberRepository.countByWorkspaceIdAndRole(workspaceId: String, role: WorkspaceMemberRole): Long`
  - `WorkspaceMemberRepository.findOldestOtherMembership(userId: String, excludedWorkspaceId: String): WorkspaceMember?`
  - `LastWorkspaceAdminException` · `WorkspaceMemberNotFoundException`

- [ ] **Step 1: 예외 2종을 만든다**

`src/main/kotlin/com/heymoa/workspace/application/exception/WorkspaceMemberNotFoundException.kt`:

```kotlin
package com.heymoa.workspace.application.exception

import com.heymoa.common.domain.BaseException

class WorkspaceMemberNotFoundException(message: String? = null, cause: Throwable? = null) :
    BaseException(message, cause)
```

`src/main/kotlin/com/heymoa/workspace/application/exception/LastWorkspaceAdminException.kt`:

```kotlin
package com.heymoa.workspace.application.exception

import com.heymoa.common.domain.BaseException

class LastWorkspaceAdminException(message: String? = null, cause: Throwable? = null) :
    BaseException(message, cause)
```

- [ ] **Step 2: `AppErrorType`에 2종을 넣는다**

`AppErrorType.kt`의 `WORKSPACE_ACCESS_DENIED` 바로 아래에 넣는다.

```kotlin
    WORKSPACE_ACCESS_DENIED(HttpStatus.FORBIDDEN, "워크스페이스를 변경할 권한이 없습니다."),
    WORKSPACE_MEMBER_NOT_FOUND(HttpStatus.NOT_FOUND, "워크스페이스 멤버를 찾을 수 없습니다."),
    LAST_WORKSPACE_ADMIN(HttpStatus.CONFLICT, "워크스페이스에는 관리자가 최소 한 명 있어야 합니다."),
```

- [ ] **Step 3: `GlobalExceptionHandler`에 매핑을 넣는다**

import 두 줄을 알파벳 순서에 맞게 추가하고(`LastWorkspaceAdminException`은 `Invitation*` 앞, `WorkspaceMemberNotFoundException`은 `WorkspaceNotFoundException` 앞), when 절에 두 줄을 넣는다.

```kotlin
            is WorkspaceAccessDeniedException -> AppErrorType.WORKSPACE_ACCESS_DENIED
            is WorkspaceMemberNotFoundException -> AppErrorType.WORKSPACE_MEMBER_NOT_FOUND
            is LastWorkspaceAdminException -> AppErrorType.LAST_WORKSPACE_ADMIN
```

- [ ] **Step 4: 리포지토리를 넓힌다**

`WorkspaceRepository.kt`:

```kotlin
interface WorkspaceRepository {
    fun save(workspace: Workspace): Workspace

    fun findById(id: String): Workspace?

    /** 멤버십 변경을 직렬화하기 위한 비관적 락. 트랜잭션 안에서만 부른다. */
    fun findByIdForUpdate(id: String): Workspace?
}
```

`WorkspaceJpaRepository.kt`:

```kotlin
package com.heymoa.workspace.infra.persistence

import com.heymoa.workspace.domain.Workspace
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query

interface WorkspaceJpaRepository : JpaRepository<Workspace, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select w from Workspace w where w.id = :id")
    fun findByIdForUpdate(id: String): Workspace?
}
```

`WorkspaceRepositoryImpl.kt`에 한 줄 추가:

```kotlin
    override fun findByIdForUpdate(id: String): Workspace? = workspaceJpaRepository.findByIdForUpdate(id)
```

`WorkspaceMemberRepository.kt`:

```kotlin
package com.heymoa.workspace.application

import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole

interface WorkspaceMemberRepository {
    fun save(workspaceMember: WorkspaceMember): WorkspaceMember

    fun findByWorkspaceIdAndUserId(workspaceId: String, userId: String): WorkspaceMember?

    fun delete(workspaceMember: WorkspaceMember)

    fun countByWorkspaceIdAndRole(workspaceId: String, role: WorkspaceMemberRole): Long

    /** 기본 워크스페이스 재지정 대상 — 그 사용자가 가장 먼저 합류한 다른 워크스페이스. */
    fun findOldestOtherMembership(userId: String, excludedWorkspaceId: String): WorkspaceMember?
}
```

`WorkspaceMemberJpaRepository.kt`:

```kotlin
package com.heymoa.workspace.infra.persistence

import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.springframework.data.jpa.repository.JpaRepository

interface WorkspaceMemberJpaRepository : JpaRepository<WorkspaceMember, String> {
    fun findByWorkspaceIdAndUserId(workspaceId: String, userId: String): WorkspaceMember?

    fun countByWorkspaceIdAndRole(workspaceId: String, role: WorkspaceMemberRole): Long

    fun findFirstByUserIdAndWorkspaceIdNotOrderByCreatedAtAsc(
        userId: String,
        workspaceId: String,
    ): WorkspaceMember?
}
```

`WorkspaceMemberRepositoryImpl.kt`에 세 줄 추가:

```kotlin
    override fun delete(workspaceMember: WorkspaceMember) = workspaceMemberJpaRepository.delete(workspaceMember)

    override fun countByWorkspaceIdAndRole(workspaceId: String, role: WorkspaceMemberRole): Long =
        workspaceMemberJpaRepository.countByWorkspaceIdAndRole(workspaceId, role)

    override fun findOldestOtherMembership(userId: String, excludedWorkspaceId: String): WorkspaceMember? =
        workspaceMemberJpaRepository.findFirstByUserIdAndWorkspaceIdNotOrderByCreatedAtAsc(userId, excludedWorkspaceId)
```

- [ ] **Step 5: 핸들러를 만든다**

`src/main/kotlin/com/heymoa/workspace/application/WorkspaceMemberChangeHandler.kt`:

```kotlin
package com.heymoa.workspace.application

import com.heymoa.user.application.UserRepository
import com.heymoa.workspace.application.exception.LastWorkspaceAdminException
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

/**
 * 역할 변경·추방·나가기가 공유하는 불변식 — **워크스페이스에 ADMIN이 최소 한 명**.
 *
 * 이것은 행 사이의 조건이라 유니크 인덱스로 표현되지 않는다(부분 유니크로 표현되는 것은 "최대
 * 한 명"이고 필요한 것의 반대다). 락 없이 개수만 세면 ADMIN 둘이 서로를 동시에 강등할 때 두
 * 트랜잭션이 각각 "2명"을 읽고 통과해 **ADMIN이 0명**이 된다. 그러면 초대도 역할 변경도 추방도
 * 할 수 없는 워크스페이스가 남고 앱 안에서는 복구할 방법이 없다.
 */
@Component
class WorkspaceMemberChangeHandler(
    private val workspaceRepository: WorkspaceRepository,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
    private val userRepository: UserRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 멤버십 변경을 워크스페이스 단위로 직렬화한다.
     *
     * **호출자는 이것을 권한 검사보다 먼저 불러야 한다.** 검사와 변경 사이에 다른 트랜잭션이
     * 끼면 막으려던 레이스가 그대로 열린다.
     */
    fun lock(workspaceId: String) {
        workspaceRepository.findByIdForUpdate(workspaceId) ?: throw WorkspaceNotFoundException()
    }

    /**
     * [member]가 ADMIN 자리에서 빠져도 ADMIN이 남는가. 마지막 한 명이면 거부한다.
     *
     * **호출자는 [member]의 역할을 바꾸기 전에 불러야 한다.** 첫 줄 가드가 `member.role`을 확인하는데
     * `changeRole()`이 이 값을 메모리상에서 즉시 바꾸기 때문이다. 변경 후에 부르면 가드가 통과해
     * 검사가 조용히 건너뛰어지고, 결과적으로 ADMIN 0명 상태를 막지 못한다.
     */
    fun requireAdminRemains(member: WorkspaceMember) {
        if (member.role != WorkspaceMemberRole.ADMIN) return
        val admins =
            workspaceMemberRepository.countByWorkspaceIdAndRole(member.workspaceId, WorkspaceMemberRole.ADMIN)
        if (admins <= 1) {
            throw LastWorkspaceAdminException()
        }
    }

    /**
     * 떠난 워크스페이스가 그 사용자의 기본이었으면 **가장 먼저 합류한 다른 워크스페이스**로 옮긴다.
     *
     * 남은 워크스페이스가 없으면 그대로 둔다 — 웹이 목록 첫 항목으로 폴백하고, 목록이 비면
     * "워크스페이스가 필요합니다" 화면을 그린다. 여기서 억지로 null을 만들지 않는 이유는
     * `defaultWorkspaceId`가 non-null 컬럼이기 때문이다.
     */
    fun repointDefaultWorkspace(userId: String, leftWorkspaceId: String) {
        val user = userRepository.findById(userId) ?: return
        if (user.defaultWorkspaceId != leftWorkspaceId) return
        val next = workspaceMemberRepository.findOldestOtherMembership(userId, leftWorkspaceId) ?: return
        user.changeDefaultWorkspace(next.workspaceId)
        userRepository.save(user)
        log.info(
            "기본 워크스페이스 재지정: userId={}, leftWorkspaceId={}, nextWorkspaceId={}",
            userId,
            leftWorkspaceId,
            next.workspaceId,
        )
    }
}
```

- [ ] **Step 6: 컴파일과 게이트를 확인한다**

Run: `./gradlew spotlessCheck build`
Expected: BUILD SUCCESSFUL

- [ ] **Step 7: 커밋**

```bash
git add src/main/kotlin/com/heymoa/workspace src/main/kotlin/com/heymoa/common/presentation/api
git commit -m "feat: 멤버십 변경 불변식 핸들러와 리포지토리·예외 추가"
```

---

### Task 3: 역할 변경 서비스

**Files:**
- Create: `src/main/kotlin/com/heymoa/workspace/application/ChangeWorkspaceMemberRoleService.kt`
- Create: `src/test/kotlin/com/heymoa/workspace/application/WorkspaceMemberChangeIT.kt`

**Interfaces:**
- Consumes: Task 2의 `WorkspaceMemberChangeHandler`, `WorkspaceAccessHandler.requireAdmin`(기존)
- Produces: `ChangeWorkspaceMemberRoleService.invoke(workspaceId: String, actorUserId: String, targetUserId: String, role: WorkspaceMemberRole)` — 반환 없음

- [ ] **Step 1: 실패하는 IT를 쓴다**

`src/test/kotlin/com/heymoa/workspace/application/WorkspaceMemberChangeIT.kt`:

```kotlin
package com.heymoa.workspace.application

import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.workspace.application.exception.LastWorkspaceAdminException
import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
import com.heymoa.workspace.application.exception.WorkspaceMemberNotFoundException
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class WorkspaceMemberChangeIT(
    private val changeWorkspaceMemberRoleService: ChangeWorkspaceMemberRoleService,
    private val workspaceMemberJpaRepository: WorkspaceMemberJpaRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `관리자가 멤버를 관리자로 올린다`() {
        val workspace = fixtures.workspace()
        val admin = fixtures.user(workspace)
        fixtures.member(workspace, admin, WorkspaceMemberRole.ADMIN)
        val target = fixtures.user(workspace)
        fixtures.member(workspace, target, WorkspaceMemberRole.MEMBER)

        changeWorkspaceMemberRoleService(
            workspaceId = requireNotNull(workspace.id),
            actorUserId = requireNotNull(admin.id),
            targetUserId = requireNotNull(target.id),
            role = WorkspaceMemberRole.ADMIN,
        )

        val updated = workspaceMemberJpaRepository.findByWorkspaceIdAndUserId(
            requireNotNull(workspace.id),
            requireNotNull(target.id),
        )
        assertThat(updated?.role).isEqualTo(WorkspaceMemberRole.ADMIN)
    }

    @Test
    fun `마지막 관리자는 강등할 수 없다`() {
        val workspace = fixtures.workspace()
        val admin = fixtures.user(workspace)
        fixtures.member(workspace, admin, WorkspaceMemberRole.ADMIN)

        assertThatThrownBy {
            changeWorkspaceMemberRoleService(
                workspaceId = requireNotNull(workspace.id),
                actorUserId = requireNotNull(admin.id),
                targetUserId = requireNotNull(admin.id),
                role = WorkspaceMemberRole.MEMBER,
            )
        }.isInstanceOf(LastWorkspaceAdminException::class.java)
    }

    @Test
    fun `관리자가 둘이면 자기를 강등할 수 있다`() {
        val workspace = fixtures.workspace()
        val admin = fixtures.user(workspace)
        fixtures.member(workspace, admin, WorkspaceMemberRole.ADMIN)
        val other = fixtures.user(workspace)
        fixtures.member(workspace, other, WorkspaceMemberRole.ADMIN)

        changeWorkspaceMemberRoleService(
            workspaceId = requireNotNull(workspace.id),
            actorUserId = requireNotNull(admin.id),
            targetUserId = requireNotNull(admin.id),
            role = WorkspaceMemberRole.MEMBER,
        )

        val updated = workspaceMemberJpaRepository.findByWorkspaceIdAndUserId(
            requireNotNull(workspace.id),
            requireNotNull(admin.id),
        )
        assertThat(updated?.role).isEqualTo(WorkspaceMemberRole.MEMBER)
    }

    @Test
    fun `멤버는 역할을 바꿀 수 없다`() {
        val workspace = fixtures.workspace()
        val actor = fixtures.user(workspace)
        fixtures.member(workspace, actor, WorkspaceMemberRole.MEMBER)
        val target = fixtures.user(workspace)
        fixtures.member(workspace, target, WorkspaceMemberRole.MEMBER)

        assertThatThrownBy {
            changeWorkspaceMemberRoleService(
                workspaceId = requireNotNull(workspace.id),
                actorUserId = requireNotNull(actor.id),
                targetUserId = requireNotNull(target.id),
                role = WorkspaceMemberRole.ADMIN,
            )
        }.isInstanceOf(WorkspaceAccessDeniedException::class.java)
    }

    @Test
    fun `멤버가 아닌 대상의 역할 변경은 거부한다`() {
        val workspace = fixtures.workspace()
        val admin = fixtures.user(workspace)
        fixtures.member(workspace, admin, WorkspaceMemberRole.ADMIN)
        val outsider = fixtures.user(workspace)

        assertThatThrownBy {
            changeWorkspaceMemberRoleService(
                workspaceId = requireNotNull(workspace.id),
                actorUserId = requireNotNull(admin.id),
                targetUserId = requireNotNull(outsider.id),
                role = WorkspaceMemberRole.ADMIN,
            )
        }.isInstanceOf(WorkspaceMemberNotFoundException::class.java)
    }
}
```

- [ ] **Step 2: 실패를 확인한다**

Run: `./gradlew test --tests 'com.heymoa.workspace.application.WorkspaceMemberChangeIT'`
Expected: FAIL — `Unresolved reference: ChangeWorkspaceMemberRoleService`

- [ ] **Step 3: 서비스를 만든다**

`src/main/kotlin/com/heymoa/workspace/application/ChangeWorkspaceMemberRoleService.kt`:

```kotlin
package com.heymoa.workspace.application

import com.heymoa.workspace.application.exception.WorkspaceMemberNotFoundException
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class ChangeWorkspaceMemberRoleService(
    private val workspaceMemberChangeHandler: WorkspaceMemberChangeHandler,
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(
        workspaceId: String,
        actorUserId: String,
        targetUserId: String,
        role: WorkspaceMemberRole,
    ) {
        // 락이 권한 검사보다 먼저다 — 검사와 변경 사이가 벌어지면 막으려던 레이스가 열린다
        workspaceMemberChangeHandler.lock(workspaceId)
        workspaceAccessHandler.requireAdmin(workspaceId, actorUserId)

        val target = workspaceMemberRepository.findByWorkspaceIdAndUserId(workspaceId, targetUserId)
            ?: throw WorkspaceMemberNotFoundException()
        if (target.role == role) return

        if (role == WorkspaceMemberRole.MEMBER) {
            workspaceMemberChangeHandler.requireAdminRemains(target)
        }
        target.changeRole(role)
        log.info(
            "워크스페이스 멤버 역할 변경 완료: workspaceId={}, actorUserId={}, targetUserId={}, role={}",
            workspaceId,
            actorUserId,
            targetUserId,
            role,
        )
    }
}
```

- [ ] **Step 4: 통과를 확인한다**

Run: `./gradlew test --tests 'com.heymoa.workspace.application.WorkspaceMemberChangeIT'`
Expected: PASS (5개)

- [ ] **Step 5: 커밋**

```bash
git add src/main/kotlin/com/heymoa/workspace/application/ChangeWorkspaceMemberRoleService.kt src/test/kotlin/com/heymoa/workspace/application/WorkspaceMemberChangeIT.kt
git commit -m "feat: 워크스페이스 멤버 역할 변경 서비스 추가"
```

---

### Task 4: 추방·나가기 서비스

**Files:**
- Create: `src/main/kotlin/com/heymoa/workspace/application/RemoveWorkspaceMemberService.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/application/LeaveWorkspaceService.kt`
- Modify: `src/test/kotlin/com/heymoa/workspace/application/WorkspaceMemberChangeIT.kt` (테스트 추가)

**Interfaces:**
- Consumes: Task 2의 핸들러
- Produces:
  - `RemoveWorkspaceMemberService.invoke(workspaceId: String, actorUserId: String, targetUserId: String)` — 반환 없음
  - `LeaveWorkspaceService.invoke(workspaceId: String, userId: String)` — 반환 없음

- [ ] **Step 1: 실패하는 테스트를 추가한다**

`WorkspaceMemberChangeIT`의 생성자에 두 서비스와 `UserJpaRepository`를 추가하고, 아래 테스트를 클래스 끝에 붙인다.

```kotlin
    @Test
    fun `관리자가 멤버를 추방하면 멤버십이 사라진다`() {
        val workspace = fixtures.workspace()
        val admin = fixtures.user(workspace)
        fixtures.member(workspace, admin, WorkspaceMemberRole.ADMIN)
        val target = fixtures.user(workspace)
        fixtures.member(workspace, target, WorkspaceMemberRole.MEMBER)

        removeWorkspaceMemberService(
            workspaceId = requireNotNull(workspace.id),
            actorUserId = requireNotNull(admin.id),
            targetUserId = requireNotNull(target.id),
        )

        assertThat(
            workspaceMemberJpaRepository.findByWorkspaceIdAndUserId(
                requireNotNull(workspace.id),
                requireNotNull(target.id),
            ),
        ).isNull()
    }

    @Test
    fun `추방 경로에 자기 자신을 넣으면 거부한다`() {
        val workspace = fixtures.workspace()
        val admin = fixtures.user(workspace)
        fixtures.member(workspace, admin, WorkspaceMemberRole.ADMIN)
        val other = fixtures.user(workspace)
        fixtures.member(workspace, other, WorkspaceMemberRole.ADMIN)

        assertThatThrownBy {
            removeWorkspaceMemberService(
                workspaceId = requireNotNull(workspace.id),
                actorUserId = requireNotNull(admin.id),
                targetUserId = requireNotNull(admin.id),
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `멤버가 나가면 멤버십이 사라진다`() {
        val workspace = fixtures.workspace()
        val admin = fixtures.user(workspace)
        fixtures.member(workspace, admin, WorkspaceMemberRole.ADMIN)
        val leaver = fixtures.user(workspace)
        fixtures.member(workspace, leaver, WorkspaceMemberRole.MEMBER)

        leaveWorkspaceService(requireNotNull(workspace.id), requireNotNull(leaver.id))

        assertThat(
            workspaceMemberJpaRepository.findByWorkspaceIdAndUserId(
                requireNotNull(workspace.id),
                requireNotNull(leaver.id),
            ),
        ).isNull()
    }

    @Test
    fun `마지막 관리자는 나갈 수 없다`() {
        val workspace = fixtures.workspace()
        val admin = fixtures.user(workspace)
        fixtures.member(workspace, admin, WorkspaceMemberRole.ADMIN)

        assertThatThrownBy {
            leaveWorkspaceService(requireNotNull(workspace.id), requireNotNull(admin.id))
        }.isInstanceOf(LastWorkspaceAdminException::class.java)
    }

    @Test
    fun `떠난 곳이 기본이었으면 가장 먼저 합류한 워크스페이스로 옮긴다`() {
        // user는 fixtures.user(home)으로 만들어져 defaultWorkspaceId가 home이다.
        val home = fixtures.workspace(name = "개인")
        val user = fixtures.user(home)
        fixtures.member(home, user, WorkspaceMemberRole.ADMIN)

        val team = fixtures.workspace(name = "제품팀")
        val teamAdmin = fixtures.user(team)
        fixtures.member(team, teamAdmin, WorkspaceMemberRole.ADMIN)
        fixtures.member(team, user, WorkspaceMemberRole.MEMBER)

        // 기본을 team으로 옮겨 두고 team에서 나간다 → home으로 되돌아와야 한다
        val stored = requireNotNull(userJpaRepository.findById(requireNotNull(user.id)).orElse(null))
        stored.changeDefaultWorkspace(requireNotNull(team.id))
        userJpaRepository.saveAndFlush(stored)

        leaveWorkspaceService(requireNotNull(team.id), requireNotNull(user.id))

        val after = requireNotNull(userJpaRepository.findById(requireNotNull(user.id)).orElse(null))
        assertThat(after.defaultWorkspaceId).isEqualTo(home.id)
    }
```

- [ ] **Step 2: 실패를 확인한다**

Run: `./gradlew test --tests 'com.heymoa.workspace.application.WorkspaceMemberChangeIT'`
Expected: FAIL — `Unresolved reference: RemoveWorkspaceMemberService`

- [ ] **Step 3: 추방 서비스를 만든다**

`src/main/kotlin/com/heymoa/workspace/application/RemoveWorkspaceMemberService.kt`:

```kotlin
package com.heymoa.workspace.application

import com.heymoa.workspace.application.exception.WorkspaceMemberNotFoundException
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class RemoveWorkspaceMemberService(
    private val workspaceMemberChangeHandler: WorkspaceMemberChangeHandler,
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(workspaceId: String, actorUserId: String, targetUserId: String) {
        workspaceMemberChangeHandler.lock(workspaceId)
        workspaceAccessHandler.requireAdmin(workspaceId, actorUserId)
        // 겸용을 허용하면 엔드포인트를 둘로 나눈 이유(권한 규칙 하나씩)가 흐려지고,
        // 웹이 자기 행의 추방 버튼을 잘못 그렸을 때 조용히 "나가기"로 성공해 버린다
        require(targetUserId != actorUserId) { "자기 자신은 추방할 수 없습니다. 나가기를 사용하세요." }

        val target = workspaceMemberRepository.findByWorkspaceIdAndUserId(workspaceId, targetUserId)
            ?: throw WorkspaceMemberNotFoundException()
        workspaceMemberChangeHandler.requireAdminRemains(target)
        workspaceMemberRepository.delete(target)
        workspaceMemberChangeHandler.repointDefaultWorkspace(targetUserId, workspaceId)
        log.info(
            "워크스페이스 멤버 추방 완료: workspaceId={}, actorUserId={}, targetUserId={}",
            workspaceId,
            actorUserId,
            targetUserId,
        )
    }
}
```

- [ ] **Step 4: 나가기 서비스를 만든다**

`src/main/kotlin/com/heymoa/workspace/application/LeaveWorkspaceService.kt`:

```kotlin
package com.heymoa.workspace.application

import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class LeaveWorkspaceService(
    private val workspaceMemberChangeHandler: WorkspaceMemberChangeHandler,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(workspaceId: String, userId: String) {
        workspaceMemberChangeHandler.lock(workspaceId)
        // 비멤버에게는 워크스페이스의 존재를 숨긴다 — 기존 requireMember와 같은 규칙이다
        val member = workspaceMemberRepository.findByWorkspaceIdAndUserId(workspaceId, userId)
            ?: throw WorkspaceNotFoundException()

        workspaceMemberChangeHandler.requireAdminRemains(member)
        workspaceMemberRepository.delete(member)
        workspaceMemberChangeHandler.repointDefaultWorkspace(userId, workspaceId)
        log.info("워크스페이스 나가기 완료: workspaceId={}, userId={}", workspaceId, userId)
    }
}
```

- [ ] **Step 5: 통과를 확인한다**

Run: `./gradlew test --tests 'com.heymoa.workspace.application.WorkspaceMemberChangeIT'`
Expected: PASS (10개)

- [ ] **Step 6: 커밋**

```bash
git add src/main/kotlin/com/heymoa/workspace/application src/test/kotlin/com/heymoa/workspace/application
git commit -m "feat: 워크스페이스 멤버 추방·나가기 서비스 추가"
```

---

### Task 5: 컨트롤러와 계약

**Files:**
- Create: `src/main/kotlin/com/heymoa/workspace/presentation/api/dto/ChangeWorkspaceMemberRoleRequest.kt`
- Modify: `src/main/kotlin/com/heymoa/workspace/presentation/api/WorkspaceMemberController.kt`
- Modify: `src/test/kotlin/com/heymoa/workspace/presentation/api/WorkspaceMemberControllerDocsTest.kt`

**Interfaces:**
- Consumes: Task 3·4의 서비스 3개
- Produces: HTTP 계약 3개. 셋 다 **204 No Content**

착수 전 `src/test/kotlin/com/heymoa/support/docs/AGENTS.md`를 읽는다.

- [ ] **Step 1: 요청 DTO를 만든다**

`src/main/kotlin/com/heymoa/workspace/presentation/api/dto/ChangeWorkspaceMemberRoleRequest.kt`:

```kotlin
package com.heymoa.workspace.presentation.api.dto

import com.heymoa.workspace.domain.WorkspaceMemberRole
import jakarta.validation.constraints.NotNull

data class ChangeWorkspaceMemberRoleRequest(
    @field:NotNull(message = "역할은 필수입니다.")
    val role: WorkspaceMemberRole,
)
```

- [ ] **Step 2: 실패하는 DocsTest를 쓴다**

`WorkspaceMemberControllerDocsTest`에 `@MockkBean` 셋을 추가하고 아래 테스트를 붙인다. `identifier`는 규칙대로 `{operationId}_{Suffix}`다. 기존 테스트의 tag/summary/description 일관성 규칙을 그대로 지킨다.

```kotlin
    @MockkBean
    private lateinit var changeWorkspaceMemberRoleService: ChangeWorkspaceMemberRoleService

    @MockkBean
    private lateinit var removeWorkspaceMemberService: RemoveWorkspaceMemberService

    @MockkBean
    private lateinit var leaveWorkspaceService: LeaveWorkspaceService

    @Test
    @WithMockMember
    fun `멤버의 역할을 바꾼다`() {
        every {
            changeWorkspaceMemberRoleService(
                DocsFixtures.WORKSPACE_ID,
                DocsFixtures.MEMBER_ID,
                DocsFixtures.OTHER_MEMBER_ID,
                WorkspaceMemberRole.ADMIN,
            )
        } returns Unit

        mockMvc.perform(
            patch("/v1/workspaces/{workspaceId}/members/{userId}", DocsFixtures.WORKSPACE_ID, DocsFixtures.OTHER_MEMBER_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"role":"ADMIN"}"""),
        )
            .andExpect(status().isNoContent)
            .andDo(
                document(
                    identifier = "changeWorkspaceMemberRole_Success",
                    resourceDetails = resourceDetails()
                        .tag("Workspace Members")
                        .summary("워크스페이스 멤버 역할 변경")
                        .description("멤버의 역할을 ADMIN·MEMBER로 바꾼다. ADMIN만 호출할 수 있고, 마지막 ADMIN은 강등할 수 없다.")
                        .requestSchema(Schema("ChangeWorkspaceMemberRoleRequest")),
                    snippets = arrayOf(
                        pathParameters(
                            tsidParameter("workspaceId", "워크스페이스 식별자", DocsFixtures.WORKSPACE_ID),
                            tsidParameter("userId", "역할을 바꿀 멤버의 사용자 식별자", DocsFixtures.OTHER_MEMBER_ID),
                        ),
                        requestFields(
                            fieldWithPath("role")
                                .description("바꿀 역할")
                                .docsField(
                                    JsonFieldType.STRING,
                                    example = "ADMIN",
                                    enumValues = WorkspaceMemberRole.entries.map { it.name },
                                ),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `마지막 관리자는 강등할 수 없다`() {
        every {
            changeWorkspaceMemberRoleService(any(), any(), any(), any())
        } throws LastWorkspaceAdminException()

        mockMvc.perform(
            patch("/v1/workspaces/{workspaceId}/members/{userId}", DocsFixtures.WORKSPACE_ID, DocsFixtures.MEMBER_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"role":"MEMBER"}"""),
        )
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.error.code").value("LAST_WORKSPACE_ADMIN"))
            .andDo(
                document(
                    identifier = "changeWorkspaceMemberRole_LastWorkspaceAdminException",
                    resourceDetails = resourceDetails()
                        .tag("Workspace Members")
                        .summary("워크스페이스 멤버 역할 변경")
                        .description("멤버의 역할을 ADMIN·MEMBER로 바꾼다. ADMIN만 호출할 수 있고, 마지막 ADMIN은 강등할 수 없다.")
                        .responseSchema(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `관리자가 아니면 역할을 바꿀 수 없다`() {
        every {
            changeWorkspaceMemberRoleService(any(), any(), any(), any())
        } throws WorkspaceAccessDeniedException()

        mockMvc.perform(
            patch("/v1/workspaces/{workspaceId}/members/{userId}", DocsFixtures.WORKSPACE_ID, DocsFixtures.OTHER_MEMBER_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"role":"ADMIN"}"""),
        )
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_ACCESS_DENIED"))
            .andDo(
                document(
                    identifier = "changeWorkspaceMemberRole_Forbidden",
                    resourceDetails = resourceDetails()
                        .tag("Workspace Members")
                        .summary("워크스페이스 멤버 역할 변경")
                        .description("멤버의 역할을 ADMIN·MEMBER로 바꾼다. ADMIN만 호출할 수 있고, 마지막 ADMIN은 강등할 수 없다.")
                        .responseSchema(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `멤버를 추방한다`() {
        every {
            removeWorkspaceMemberService(
                DocsFixtures.WORKSPACE_ID,
                DocsFixtures.MEMBER_ID,
                DocsFixtures.OTHER_MEMBER_ID,
            )
        } returns Unit

        mockMvc.perform(
            delete("/v1/workspaces/{workspaceId}/members/{userId}", DocsFixtures.WORKSPACE_ID, DocsFixtures.OTHER_MEMBER_ID),
        )
            .andExpect(status().isNoContent)
            .andDo(
                document(
                    identifier = "removeWorkspaceMember_Success",
                    resourceDetails = resourceDetails()
                        .tag("Workspace Members")
                        .summary("워크스페이스 멤버 추방")
                        .description("멤버를 워크스페이스에서 내보낸다. ADMIN만 호출할 수 있고, 자기 자신은 대상이 될 수 없다.")
                        .responseSchema(Schema("Empty")),
                    snippets = arrayOf(
                        pathParameters(
                            tsidParameter("workspaceId", "워크스페이스 식별자", DocsFixtures.WORKSPACE_ID),
                            tsidParameter("userId", "내보낼 멤버의 사용자 식별자", DocsFixtures.OTHER_MEMBER_ID),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `멤버가 아닌 대상은 추방할 수 없다`() {
        every {
            removeWorkspaceMemberService(any(), any(), any())
        } throws WorkspaceMemberNotFoundException()

        mockMvc.perform(
            delete("/v1/workspaces/{workspaceId}/members/{userId}", DocsFixtures.WORKSPACE_ID, DocsFixtures.OTHER_MEMBER_ID),
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_MEMBER_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "removeWorkspaceMember_WorkspaceMemberNotFoundException",
                    resourceDetails = resourceDetails()
                        .tag("Workspace Members")
                        .summary("워크스페이스 멤버 추방")
                        .description("멤버를 워크스페이스에서 내보낸다. ADMIN만 호출할 수 있고, 자기 자신은 대상이 될 수 없다.")
                        .responseSchema(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `자기 자신은 추방할 수 없다`() {
        every {
            removeWorkspaceMemberService(any(), any(), any())
        } throws IllegalArgumentException("자기 자신은 추방할 수 없습니다. 나가기를 사용하세요.")

        mockMvc.perform(
            delete("/v1/workspaces/{workspaceId}/members/{userId}", DocsFixtures.WORKSPACE_ID, DocsFixtures.MEMBER_ID),
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                document(
                    identifier = "removeWorkspaceMember_BadRequest",
                    resourceDetails = resourceDetails()
                        .tag("Workspace Members")
                        .summary("워크스페이스 멤버 추방")
                        .description("멤버를 워크스페이스에서 내보낸다. ADMIN만 호출할 수 있고, 자기 자신은 대상이 될 수 없다.")
                        .responseSchema(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `워크스페이스를 나간다`() {
        every { leaveWorkspaceService(DocsFixtures.WORKSPACE_ID, DocsFixtures.MEMBER_ID) } returns Unit

        mockMvc.perform(delete("/v1/workspaces/{workspaceId}/members/me", DocsFixtures.WORKSPACE_ID))
            .andExpect(status().isNoContent)
            .andDo(
                document(
                    identifier = "leaveWorkspace_Success",
                    resourceDetails = resourceDetails()
                        .tag("Workspace Members")
                        .summary("워크스페이스 나가기")
                        .description("본인이 워크스페이스에서 나간다. 마지막 ADMIN은 나갈 수 없다.")
                        .responseSchema(Schema("Empty")),
                    snippets = arrayOf(
                        pathParameters(
                            tsidParameter("workspaceId", "나갈 워크스페이스 식별자", DocsFixtures.WORKSPACE_ID),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { leaveWorkspaceService(DocsFixtures.WORKSPACE_ID, DocsFixtures.MEMBER_ID) }
    }

    @Test
    @WithMockMember
    fun `마지막 관리자는 나갈 수 없다`() {
        every { leaveWorkspaceService(any(), any()) } throws LastWorkspaceAdminException()

        mockMvc.perform(delete("/v1/workspaces/{workspaceId}/members/me", DocsFixtures.WORKSPACE_ID))
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.error.code").value("LAST_WORKSPACE_ADMIN"))
            .andDo(
                document(
                    identifier = "leaveWorkspace_LastWorkspaceAdminException",
                    resourceDetails = resourceDetails()
                        .tag("Workspace Members")
                        .summary("워크스페이스 나가기")
                        .description("본인이 워크스페이스에서 나간다. 마지막 ADMIN은 나갈 수 없다.")
                        .responseSchema(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }
```

**주의:** `DocsFixtures`에 `OTHER_MEMBER_ID`가 없으면 먼저 추가한다(13자리 Crockford Base32 고정값). 동적·무작위 값을 example로 쓰지 않는다.

필요한 import: `org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.patch` · `.delete`, `org.springframework.restdocs.payload.PayloadDocumentation.requestFields`, `com.heymoa.workspace.application.exception.LastWorkspaceAdminException` · `WorkspaceAccessDeniedException` · `WorkspaceMemberNotFoundException`, 그리고 서비스 3개.

**`removeWorkspaceMember`의 400은 `IllegalArgumentException`을 stub으로 던져 만든다.** 서비스의 `require`가 실제로 그 예외를 던지고 `GlobalExceptionHandler`가 `BAD_REQUEST`로 받으므로 가상 오류가 아니다 — DocsTest AGENTS.md의 "발생하지 않는 가상 예외를 문서화하지 않는다"에 걸리지 않는다.

- [ ] **Step 3: 실패를 확인한다**

Run: `./gradlew test --tests 'com.heymoa.workspace.presentation.api.WorkspaceMemberControllerDocsTest'`
Expected: FAIL — 404 (핸들러 메서드가 없다)

- [ ] **Step 4: 컨트롤러에 엔드포인트 3개를 넣는다**

`WorkspaceMemberController.kt` — 생성자에 서비스 셋을 추가하고 메서드 셋을 붙인다.

```kotlin
    @PatchMapping("/v1/workspaces/{workspaceId}/members/{userId}")
    fun changeWorkspaceMemberRole(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) workspaceId: String,
        @PathVariable @Size(min = 13, max = 13) userId: String,
        @RequestBody @Valid request: ChangeWorkspaceMemberRoleRequest,
    ): ResponseEntity<Unit> {
        changeWorkspaceMemberRoleService(workspaceId, principal.userId, userId, request.role)
        return ResponseEntity.noContent().build()
    }

    @DeleteMapping("/v1/workspaces/{workspaceId}/members/{userId}")
    fun removeWorkspaceMember(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) workspaceId: String,
        @PathVariable @Size(min = 13, max = 13) userId: String,
    ): ResponseEntity<Unit> {
        removeWorkspaceMemberService(workspaceId, principal.userId, userId)
        return ResponseEntity.noContent().build()
    }

    // 정적 경로라 Spring이 {userId}보다 먼저 매칭한다
    @DeleteMapping("/v1/workspaces/{workspaceId}/members/me")
    fun leaveWorkspace(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) workspaceId: String,
    ): ResponseEntity<Unit> {
        leaveWorkspaceService(workspaceId, principal.userId)
        return ResponseEntity.noContent().build()
    }
```

- [ ] **Step 5: 통과를 확인한다**

Run: `./gradlew test --tests 'com.heymoa.workspace.presentation.api.WorkspaceMemberControllerDocsTest'`
Expected: PASS (11개 — 기존 3 + 신규 8)

- [ ] **Step 6: 계약을 생성하고 눈으로 확인한다**

Run: `./gradlew clean openapi3`
Expected: BUILD SUCCESSFUL. **`clean`을 빼지 않는다** — 옛 스니펫이 섞여 삭제된 경로가 되살아난다.

확인:

```bash
grep -c "^  /" build/api-spec/openapi3.yml
grep -n "members/{userId}\|members/me" build/api-spec/openapi3.yml
```

Expected: 경로 수가 이전(38)보다 2 늘어 40. `members/{userId}`에 patch·delete가, `members/me`에 delete가 있다.

- [ ] **Step 7: 커밋**

```bash
git add src/main/kotlin/com/heymoa/workspace/presentation src/test/kotlin/com/heymoa/workspace/presentation src/test/kotlin/com/heymoa/support/docs
git commit -m "feat: 멤버 역할 변경·추방·나가기 API 추가"
```

---

### Task 6: 동시성 IT — 락이 실제로 도는지

**이 태스크를 건너뛰지 않는다.** Task 2~5 전체가 이 한 가지 시나리오를 막으려고 락을 잡는 것이라, 이 테스트가 없으면 락이 실제로 도는지 아무도 모른다.

**Files:**
- Create: `src/test/kotlin/com/heymoa/workspace/application/WorkspaceMemberConcurrencyIT.kt`

**Interfaces:**
- Consumes: Task 3의 `ChangeWorkspaceMemberRoleService`
- Produces: 없음 (검증 전용)

- [ ] **Step 1: 테스트를 쓴다**

`AbstractIntegrationTest`는 `@Transactional`이 아니므로(정리는 `PostgresDataCleanupExtension`이 한다) 두 스레드가 각자 트랜잭션을 열고 커밋된 데이터를 본다.

```kotlin
package com.heymoa.workspace.application

import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class WorkspaceMemberConcurrencyIT(
    private val changeWorkspaceMemberRoleService: ChangeWorkspaceMemberRoleService,
    private val workspaceMemberJpaRepository: WorkspaceMemberJpaRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `관리자 둘이 서로를 동시에 강등해도 관리자가 한 명은 남는다`() {
        val workspace = fixtures.workspace()
        val first = fixtures.user(workspace)
        fixtures.member(workspace, first, WorkspaceMemberRole.ADMIN)
        val second = fixtures.user(workspace)
        fixtures.member(workspace, second, WorkspaceMemberRole.ADMIN)

        val workspaceId = requireNotNull(workspace.id)
        val firstId = requireNotNull(first.id)
        val secondId = requireNotNull(second.id)

        val ready = CountDownLatch(2)
        val go = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        val failures = java.util.Collections.synchronizedList(mutableListOf<Throwable>())

        val demote = { actorId: String, targetId: String ->
            Runnable {
                ready.countDown()
                go.await()
                runCatching {
                    changeWorkspaceMemberRoleService(workspaceId, actorId, targetId, WorkspaceMemberRole.MEMBER)
                }.onFailure { failures.add(it) }
            }
        }

        executor.submit(demote(firstId, secondId))
        executor.submit(demote(secondId, firstId))

        ready.await(5, TimeUnit.SECONDS)
        go.countDown()
        executor.shutdown()
        assertThat(executor.awaitTermination(20, TimeUnit.SECONDS)).isTrue()

        val admins = workspaceMemberJpaRepository.countByWorkspaceIdAndRole(workspaceId, WorkspaceMemberRole.ADMIN)
        assertThat(admins).isEqualTo(1L)
        assertThat(failures).hasSize(1)
    }
}
```

- [ ] **Step 2: 돌려서 통과를 확인한다**

Run: `./gradlew test --tests 'com.heymoa.workspace.application.WorkspaceMemberConcurrencyIT'`
Expected: PASS

- [ ] **Step 3: 락을 빼면 실제로 깨지는지 확인한다 (되돌린다)**

`ChangeWorkspaceMemberRoleService`의 `workspaceMemberChangeHandler.lock(workspaceId)` 줄을 임시로 주석 처리하고 위 테스트를 **5회** 돌린다.

Run: `./gradlew test --tests 'com.heymoa.workspace.application.WorkspaceMemberConcurrencyIT' --rerun-tasks`
Expected: 최소 한 번은 FAIL (`admins`가 0). 실패를 확인했으면 **주석을 되돌린다.**

락 없이도 5회 내내 통과하면 타이밍이 안 맞은 것이다. 두 스레드가 같은 순간에 개수를 읽도록 `go` latch 뒤에 짧은 스핀을 넣어 다시 확인한다. **이 단계를 건너뛰면 이 테스트가 거울인지 아닌지 모른다.**

- [ ] **Step 4: 커밋**

```bash
git add src/test/kotlin/com/heymoa/workspace/application/WorkspaceMemberConcurrencyIT.kt
git commit -m "test: 관리자 동시 강등 레이스 통합 테스트 추가"
```

---

### Task 7: 인수 테스트 — 소유권 이전 흐름

**Files:**
- Modify: `src/test/kotlin/com/heymoa/support/acceptance/WorkspaceSteps.kt`
- Create: `src/test/kotlin/com/heymoa/acceptance/WorkspaceMembershipAcceptanceTest.kt`

**Interfaces:**
- Consumes: Task 5의 엔드포인트 3개
- Produces: `WorkspaceSteps.역할을_바꾼다(...)` · `추방한다(...)` · `나간다(...)`

- [ ] **Step 1: Steps에 실행 단계를 추가한다**

`WorkspaceSteps.kt`의 `// ── 실행 ──` 구역에 붙인다. 기존 `초대한다`와 같은 RestAssured 체인이다.

```kotlin
    fun 역할을_바꾼다(관리자: User, 워크스페이스: Workspace, 대상: User, 역할: WorkspaceMemberRole) {
        auth.로그인한(관리자)
            .body(mapOf("role" to 역할.name))
            .patch("/v1/workspaces/${워크스페이스.id}/members/${대상.id}")
            .then()
            .statusCode(204)
    }

    fun 추방한다(관리자: User, 워크스페이스: Workspace, 대상: User) {
        auth.로그인한(관리자)
            .delete("/v1/workspaces/${워크스페이스.id}/members/${대상.id}")
            .then()
            .statusCode(204)
    }

    fun 나간다(사용자: User, 워크스페이스: Workspace) {
        auth.로그인한(사용자)
            .delete("/v1/workspaces/${워크스페이스.id}/members/me")
            .then()
            .statusCode(204)
    }

    /** 멤버 목록을 조회해 userId 배열을 돌려준다. 응답 코드를 단언하지 않는 조회용. */
    fun 멤버_목록을_조회한다(사용자: User, 워크스페이스: Workspace): ValidatableResponse = auth.로그인한(사용자)
        .get("/v1/workspaces/${워크스페이스.id}/members")
        .then()
```

`auth.로그인한(...)`이 `RequestSpecification`을 돌려주는지, `body()` 앞에 `contentType`이 필요한지는 기존 `초대한다`를 그대로 본떠 맞춘다.

- [ ] **Step 2: 인수 테스트를 쓴다**

`src/test/kotlin/com/heymoa/acceptance/WorkspaceMembershipAcceptanceTest.kt`. 기존 `WorkspaceInvitationAcceptanceTest`의 클래스 선언·주입 방식을 그대로 따른다.

```kotlin
package com.heymoa.acceptance

import com.heymoa.support.acceptance.AbstractAcceptanceTest
import com.heymoa.support.acceptance.WorkspaceSteps
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.hamcrest.Matchers.hasItem
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.Test

class WorkspaceMembershipAcceptanceTest(private val 워크스페이스: WorkspaceSteps) : AbstractAcceptanceTest() {
    @Test
    fun `관리자를 넘기고 원래 관리자가 나가면 목록에서 사라진다`() {
        val 제품팀 = 워크스페이스.워크스페이스를_만든다("제품팀")
        val 관리자 = 워크스페이스.사용자를_만든다("관리자", "admin@example.com")
        워크스페이스.참여시킨다(제품팀, 관리자, WorkspaceMemberRole.ADMIN)
        val 후임 = 워크스페이스.사용자를_만든다("후임", "successor@example.com")

        val 초대ID = 워크스페이스.초대한다(관리자, 제품팀, "successor@example.com", WorkspaceMemberRole.MEMBER)
        워크스페이스.초대를_수락한다(후임, 초대ID)

        워크스페이스.역할을_바꾼다(관리자, 제품팀, 후임, WorkspaceMemberRole.ADMIN)
        워크스페이스.나간다(관리자, 제품팀)

        워크스페이스.멤버_목록을_조회한다(후임, 제품팀)
            .statusCode(200)
            .body("data.members.userId", not(hasItem(관리자.id)))
            .body("data.members.userId", hasItem(후임.id))
    }

    @Test
    fun `추방당하면 그 워크스페이스를 더 이상 조회할 수 없다`() {
        val 제품팀 = 워크스페이스.워크스페이스를_만든다("제품팀")
        val 관리자 = 워크스페이스.사용자를_만든다("관리자", "admin2@example.com")
        워크스페이스.참여시킨다(제품팀, 관리자, WorkspaceMemberRole.ADMIN)
        val 멤버 = 워크스페이스.사용자를_만든다("멤버", "member2@example.com")

        val 초대ID = 워크스페이스.초대한다(관리자, 제품팀, "member2@example.com", WorkspaceMemberRole.MEMBER)
        워크스페이스.초대를_수락한다(멤버, 초대ID)

        워크스페이스.추방한다(관리자, 제품팀, 멤버)

        // 비멤버에게는 존재를 숨긴다
        워크스페이스.멤버_목록을_조회한다(멤버, 제품팀).statusCode(404)
    }

    @Test
    fun `추방한 사람을 다시 초대할 수 있다`() {
        val 제품팀 = 워크스페이스.워크스페이스를_만든다("제품팀")
        val 관리자 = 워크스페이스.사용자를_만든다("관리자", "admin3@example.com")
        워크스페이스.참여시킨다(제품팀, 관리자, WorkspaceMemberRole.ADMIN)
        val 멤버 = 워크스페이스.사용자를_만든다("멤버", "member3@example.com")

        val 첫_초대ID = 워크스페이스.초대한다(관리자, 제품팀, "member3@example.com", WorkspaceMemberRole.MEMBER)
        워크스페이스.초대를_수락한다(멤버, 첫_초대ID)
        워크스페이스.추방한다(관리자, 제품팀, 멤버)

        // 대기 중 초대도 멤버십도 없으므로 중복 판정에 걸리지 않는다 (설계 §7.4)
        val 두번째_초대ID = 워크스페이스.초대한다(관리자, 제품팀, "member3@example.com", WorkspaceMemberRole.MEMBER)
        워크스페이스.초대를_수락한다(멤버, 두번째_초대ID)

        워크스페이스.멤버_목록을_조회한다(관리자, 제품팀)
            .statusCode(200)
            .body("data.members.userId", hasItem(멤버.id))
    }
}
```

**단일 엔드포인트 검증을 여기 넣지 않는다** — 권한·404·409는 DocsTest와 IT가 이미 본다. 여기 있는 셋은 전부 **API 사이의 연결**이 주제다.

- [ ] **Step 3: 전체 게이트**

Run: `./gradlew spotlessCheck build`
Expected: BUILD SUCCESSFUL

- [ ] **Step 4: 커밋**

```bash
git add src/test/kotlin/com/heymoa
git commit -m "test: 워크스페이스 멤버십 인수 테스트 추가"
```

- [ ] **Step 5: 계약 미러를 옮긴다 (사용자 확인 뒤)**

**서버 PR을 올리기 전에 미러가 먼저 간다.** 반대로 하면 배포 창 동안 웹이 낡은 계약으로 코드를 생성한다.

1. docs repo(`../docs`)에서 `origin/main`의 `INDEX.md`를 읽고 → 현재 단계 폴더의 `interfaces/api-registry.md`에서 복사 방향을 확인한다. **깊은 경로를 외워서 쓰지 않는다** — 2026-07-26과 2026-08-02에 두 번 옮겨졌다
2. `build/api-spec/openapi3.yml`을 그 위치의 `openapi3-server.yml`로 복사하고 경로 수 표기를 갱신한다
3. **docs repo push는 사용자 확인 뒤에 한다** (그 레포 `AGENTS.md` 규칙)

---

# Phase B — 웹 관리 조작 (APP-380)

착수 전 `pnpm install`(새 워크트리는 `node_modules`가 공유되지 않는다).

### Task 8: 계약 핸드오프와 MSW 목

**Files:**
- Modify: `openapi3.yml`
- Modify: `lib/api/generated/**` (생성물 — 손으로 고치지 않는다)
- Modify: `lib/mocks/db.ts`
- Modify: `lib/mocks/rest-handlers.ts:508-560`

**Interfaces:**
- Consumes: Phase A의 계약
- Produces: `useChangeWorkspaceMemberRole` · `useRemoveWorkspaceMember` · `useLeaveWorkspace` 훅(정확한 이름은 orval 산출물에서 확인), `mockDb.changeMemberRole` · `mockDb.removeMember`

- [ ] **Step 1: 계약을 갱신한다**

docs repo의 `openapi3-server.yml`에서 복사하고 **`/internal/**` 3경로를 지운다.** 그대로 복사하면 브라우저가 부르지 않는 훅과 목이 생긴다.

Run: `pnpm orval`
Expected: `lib/api/generated/workspace-members/workspace-members.ts`에 훅 3개가 늘어난다

- [ ] **Step 2: 생성된 훅 이름을 확인한다**

```bash
grep -n "export const use" lib/api/generated/workspace-members/workspace-members.ts
```

이 이름을 이후 스텝에서 그대로 쓴다.

- [ ] **Step 3: 목 DB에 함수를 넣는다**

`lib/mocks/db.ts`의 `listMembers` 옆에 추가한다. `state.members`는 `(워크스페이스, 유저)` 쌍이다.

```ts
  changeMemberRole(workspaceId: string, userId: string, role: MockMember["role"]) {
    const member = state.members.find(
      (m) => m.workspaceId === workspaceId && m.userId === userId
    );
    if (!member) fail("WORKSPACE_MEMBER_NOT_FOUND");
    // 마지막 관리자 강등을 목에서도 막는다 — 웹의 409 문구를 테스트가 실제로 지나게 하려면 필요하다
    const admins = state.members.filter(
      (m) => m.workspaceId === workspaceId && m.role === "ADMIN"
    );
    if (role !== "ADMIN" && member.role === "ADMIN" && admins.length <= 1) {
      fail("LAST_WORKSPACE_ADMIN");
    }
    member.role = role;
  },

  removeMember(workspaceId: string, userId: string) {
    const index = state.members.findIndex(
      (m) => m.workspaceId === workspaceId && m.userId === userId
    );
    if (index < 0) fail("WORKSPACE_MEMBER_NOT_FOUND");
    const member = state.members[index];
    const admins = state.members.filter(
      (m) => m.workspaceId === workspaceId && m.role === "ADMIN"
    );
    if (member.role === "ADMIN" && admins.length <= 1) fail("LAST_WORKSPACE_ADMIN");
    state.members.splice(index, 1);
  },
```

`fail()`의 정확한 시그니처는 같은 파일의 `ALREADY_WORKSPACE_MEMBER` 사용부를 보고 맞춘다.

- [ ] **Step 4: MSW 핸들러를 넣는다**

`rest-handlers.ts`의 `// Workspace members / invitations / notifications` 블록에 추가한다. 핸들러는 **명시적 override 응답**으로 돌려준다 — orval 기본 목을 쓰지 않는다.

```ts
  http.patch(
    "*/v1/workspaces/:workspaceId/members/:userId",
    async ({ params, request }) => {
      const body = (await request.json()) as { role: "ADMIN" | "MEMBER" };
      mockDb.changeMemberRole(id(params.workspaceId), id(params.userId), body.role);
      return new HttpResponse(null, { status: 204 });
    }
  ),
  // 정적 경로가 :userId보다 먼저 와야 한다 — MSW는 등록 순서대로 매칭한다
  http.delete("*/v1/workspaces/:workspaceId/members/me", ({ params }) => {
    mockDb.removeMember(id(params.workspaceId), MOCK_USER_ID);
    return new HttpResponse(null, { status: 204 });
  }),
  http.delete("*/v1/workspaces/:workspaceId/members/:userId", ({ params }) => {
    mockDb.removeMember(id(params.workspaceId), id(params.userId));
    return new HttpResponse(null, { status: 204 });
  }),
```

`MOCK_USER_ID`의 실제 이름은 같은 파일에서 현재 사용자를 집는 방식을 보고 맞춘다.

- [ ] **Step 5: 게이트**

Run: `pnpm test:run && pnpm lint && pnpm typecheck`
Expected: 전부 통과

- [ ] **Step 6: 커밋**

```bash
git add openapi3.yml lib/api/generated lib/mocks
git commit -m "[APP-380] 멤버 역할 변경·추방 계약과 목 추가"
```

---

### Task 9: 멤버 행에 역할 드롭다운과 추방

**Files:**
- Modify: `components/settings/members-settings.tsx:120-188`
- Modify: `components/settings/members-settings.test.tsx`

**Interfaces:**
- Consumes: Task 8의 생성 훅과 목
- Produces: `MemberRow`가 `canManage: boolean`을 받는다

- [ ] **Step 1: 실패하는 테스트를 쓴다**

`members-settings.test.tsx`에 추가한다. 기존 테스트의 렌더 헬퍼와 목 사용자 설정을 그대로 쓴다.

```tsx
it("관리자에게만 역할 드롭다운과 추방 버튼을 보인다", async () => {
  // ADMIN으로 렌더 → 다른 멤버 행에 역할 select와 "내보내기" 버튼이 있다
  // MEMBER로 렌더 → 둘 다 없다
});

it("자기 행에는 추방 버튼을 그리지 않는다", async () => {
  // ADMIN으로 렌더 → 내 행에는 "내보내기"가 없다
});

it("역할을 바꾸면 목록이 갱신된다", async () => {
  // select를 MEMBER로 바꾼다 → 그 행의 역할 배지가 "멤버"가 된다
});

it("마지막 관리자를 강등하면 409 문구를 보인다", async () => {
  // 관리자가 나 혼자인 목 상태에서 나를 MEMBER로 바꾼다
  // → "마지막 관리자는 강등할 수 없습니다."가 화면에 있다
});
```

- [ ] **Step 2: 실패를 확인한다**

Run: `pnpm test:run members-settings`
Expected: FAIL — select와 버튼이 없다

- [ ] **Step 3: `MemberRow`에 컨트롤을 넣는다**

`MembersSettings`에서 `<MemberRow ... canManage={canManage} workspaceId={workspaceId} />`로 넘기고, `MemberRow`를 이렇게 고친다.

```tsx
function MemberRow({
  member,
  isMe,
  canManage,
  workspaceId,
}: {
  member: WorkspaceMemberListResponseDataMembersItem;
  isMe: boolean;
  canManage: boolean;
  workspaceId: string;
}) {
  const queryClient = useQueryClient();
  const invalidateMembers = () =>
    queryClient.invalidateQueries({
      queryKey: getGetWorkspaceMembersQueryKey(workspaceId),
    });

  // 실패해도 재조회한다 — 서버 상태가 이미 바뀌었을 수 있다(APP-187에서 배운 자리)
  const changeRole = useChangeWorkspaceMemberRole({
    mutation: { onSettled: invalidateMembers },
  });
  const remove = useRemoveWorkspaceMember({
    mutation: { onSettled: invalidateMembers },
  });

  return (
    <li className="flex min-h-[52px] items-center gap-3 px-4 py-2.5">
      <div className="min-w-0 flex-1">
        <p className="flex items-center gap-1.5 text-sm font-medium text-[var(--el-ink)]">
          <span className="truncate">{member.name}</span>
          {isMe ? (
            <span className="shrink-0 text-xs font-normal text-[var(--el-muted)]">
              (나)
            </span>
          ) : null}
        </p>
        <p className="truncate text-xs text-[var(--el-muted)]">
          {member.email}
        </p>
      </div>

      {canManage ? (
        <select
          aria-label={`${member.name} 역할`}
          value={member.role}
          disabled={changeRole.isPending}
          onChange={(event) =>
            changeRole.mutate({
              workspaceId,
              userId: member.userId,
              data: { role: event.target.value as "ADMIN" | "MEMBER" },
            })
          }
          className="h-[30px] rounded-block border border-[var(--el-hairline)] bg-white px-2 text-xs"
        >
          <option value="MEMBER">멤버</option>
          <option value="ADMIN">관리자</option>
        </select>
      ) : (
        <RoleChip role={member.role} />
      )}

      <p className="w-[120px] shrink-0 text-right text-xs text-[var(--el-muted)]">
        {formatAppDate(member.joinedAt, {
          year: "numeric",
          month: "long",
          day: "numeric",
        })}
      </p>

      {/* 자기 행에는 그리지 않는다 — 서버도 400으로 막지만 UI가 먼저 없앤다 */}
      {canManage && !isMe ? (
        <Button
          variant="outline"
          size="sm"
          className="h-[30px] shrink-0"
          loading={remove.isPending}
          onClick={() => {
            setConfirmOpen(true);
          }}
        >
          내보내기
        </Button>
      ) : null}
    </li>
  );
}
```

**확인 다이얼로그는 `components/ui/alert-dialog.tsx`(base-ui `AlertDialog`)를 쓴다.** 이 레포는
`window.confirm`을 한 군데도 쓰지 않는다 — 네이티브 confirm은 디자인 시스템 밖이고 e2e에서
다루기도 나쁘다. 트리거 버튼과 `AlertDialogContent` 안의 확인 버튼을 나누고, 확인 버튼의
`onClick`에서 mutate한다. 열림 상태는 `const [confirmOpen, setConfirmOpen] = useState(false)`로
지역에 둔다.

`useChangeWorkspaceMemberRole`·`useRemoveWorkspaceMember`·`getGetWorkspaceMembersQueryKey`의 정확한 이름은 Task 8 Step 2에서 확인한 값을 쓴다. mutation 실패 토스트는 전역 `MutationCache.onError`가 자동으로 띄우므로 `suppressErrorToast`를 켜지 않는다.

- [ ] **Step 4: 통과를 확인한다**

Run: `pnpm test:run members-settings`
Expected: PASS

- [ ] **Step 5: 전체 게이트**

Run: `pnpm test:run && pnpm lint && pnpm typecheck && pnpm build && pnpm test:e2e`
Expected: 전부 통과

- [ ] **Step 6: 커밋**

```bash
git add components/settings
git commit -m "[APP-380] 멤버 탭에 역할 변경과 추방 추가"
```

---

# Phase C — 웹 나가기 (APP-381)

착수 전 APP-380이 `dev`에 들어갔는지 확인한다. 같은 파일을 건드린다.

### Task 10: 워크스페이스 나가기

**Files:**
- Modify: `components/settings/members-settings.tsx` (하단에 섹션 추가)
- Modify: `components/settings/members-settings.test.tsx`

**Interfaces:**
- Consumes: Task 8의 `useLeaveWorkspace`
- Produces: 없음

- [ ] **Step 1: 실패하는 테스트를 쓴다**

```tsx
it("역할과 무관하게 나가기 버튼을 보인다", async () => {
  // MEMBER로 렌더 → "워크스페이스 나가기"가 있다
});

it("나가면 남은 워크스페이스로 이동한다", async () => {
  // 나가기 → confirm 승인 → router.replace가 남은 워크스페이스 경로로 불린다
});

it("마지막 관리자가 나가려 하면 409 문구를 보인다", async () => {
  // "마지막 관리자는 나갈 수 없습니다. 다른 멤버를 관리자로 지정한 뒤 다시 시도하세요."
});
```

- [ ] **Step 2: 실패를 확인한다**

Run: `pnpm test:run members-settings`
Expected: FAIL

- [ ] **Step 3: 나가기 섹션을 만든다**

`MembersSettings`의 반환 JSX 맨 아래(`canManage` 블록 뒤)에 `<LeaveWorkspaceSection workspaceId={workspaceId} />`를 넣고 컴포넌트를 추가한다.

```tsx
function LeaveWorkspaceSection({ workspaceId }: { workspaceId: string }) {
  const router = useRouter();
  const queryClient = useQueryClient();
  // 실패 문구를 화면에 남겨야 해서 전역 토스트를 끈다 — 사라지면 왜 막혔는지 알 수 없다
  const leave = useLeaveWorkspace({
    mutation: { meta: { suppressErrorToast: true } },
  });
  const [leaveError, setLeaveError] = useState<unknown>(null);

  return (
    <div className="mt-10 border-t border-[var(--el-hairline)] pt-6">
      <p className="text-sm text-[var(--el-ink)]">워크스페이스 나가기</p>
      <p className="mt-1 text-xs text-[var(--el-muted)]">
        나가면 이 워크스페이스의 노트와 회의 기록에 접근할 수 없습니다.
      </p>
      {leaveError ? (
        <p role="alert" className="mt-2 text-xs text-[var(--el-danger)]">
          {errorMessageOf(leaveError)}
        </p>
      ) : null}
      <Button
        variant="outline"
        size="sm"
        className="mt-3 h-[30px]"
        loading={leave.isPending}
        onClick={async () => {
          setLeaveError(null);
          try {
            await leave.mutateAsync({ workspaceId });
          } catch (error) {
            setLeaveError(error);
            return;
          }
          // 남은 워크스페이스로 이동한다. auth-callback-client와 같은 규칙을 쓴다
          await queryClient.invalidateQueries();
          const response = await getWorkspaces();
          const items =
            response.status === 200 && response.data.success
              ? (response.data.data?.workspaces ?? [])
              : [];
          const next = items.find((item) => item.isDefault) ?? items[0];
          router.replace(next ? `/w/${next.workspaceId}` : "/");
        }}
      >
        나가기
      </Button>
    </div>
  );
}
```

확인 다이얼로그는 위와 같이 `AlertDialog`를 쓴다.

`mutateAsync`를 쓰는 이유는 성공 뒤 이동을 이어서 해야 하기 때문이다 — per-mutate `onSuccess` 콜백은 StrictMode 리마운트에서 유실된다(APP-186에서 밟은 자리).

- [ ] **Step 4: 통과를 확인한다**

Run: `pnpm test:run members-settings`
Expected: PASS

- [ ] **Step 5: 전체 게이트 + 커밋**

Run: `pnpm test:run && pnpm lint && pnpm typecheck && pnpm build && pnpm test:e2e`

```bash
git add components/settings
git commit -m "[APP-381] 워크스페이스 나가기 추가"
```

---

### Task 11: 추방당한 뒤 404 처리

**Files:**
- 착수 시 확인 후 결정 (아래 Step 1)

**Interfaces:**
- Consumes: 없음
- Produces: 없음

- [ ] **Step 1: 지금 어떻게 다루는지 먼저 본다**

```bash
grep -rn "404\|notFound\|WORKSPACE_NOT_FOUND" app/w components/workspace lib/api --include='*.ts' --include='*.tsx' | grep -v "\.test\." | head -20
```

**이미 처리가 있으면 새로 만들지 않는다.** 워크스페이스 404를 목록으로 돌려보내는 경계가 이미 있으면 이 태스크는 "확인했고 추가 작업 없음"으로 닫고 그 근거를 이슈 댓글에 남긴다.

- [ ] **Step 2: 없으면 경계를 만든다**

`/w/[workspaceId]` 아래의 주 조회가 `WORKSPACE_NOT_FOUND`를 받으면 `router.replace("/")`로 보낸다. 토스트만 띄우면 빈 화면이 남는다(rule `error-loading`의 "주 데이터 실패" 줄).

- [ ] **Step 3: 테스트 + 게이트 + 커밋**

Run: `pnpm test:run && pnpm lint && pnpm typecheck && pnpm build && pnpm test:e2e`

```bash
git add .
git commit -m "[APP-381] 추방당한 워크스페이스 접근을 목록으로 돌려보냄"
```

---

## 완료 정의

- [ ] 서버 `./gradlew spotlessCheck build` 통과, 동시성 IT가 락 제거 시 실제로 깨지는 것을 확인함
- [ ] `./gradlew clean openapi3` 경로 수 40, docs repo 미러 push됨(사용자 확인 뒤)
- [ ] 웹 게이트 5종 통과
- [ ] APP-379·380·381 각각 codex 리뷰(`codex exec review --base dev`) P1·P2 처리
- [ ] Linear 세 이슈 Done + 완료 댓글
