# Organization Dashboard Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build the first organization-aware `/dashboard` experience by exposing organization lookup/update APIs and connecting the web dashboard pages to generated organization data.

**Architecture:** Continue from the existing `default-organization-signup` server worktree branch because it already contains the organization foundation. Add `organizations.public_id`, application-level membership/owner authorization, and `/v1/organizations` APIs on the server. In `realillust-web`, add a separate dashboard route group that uses server-side cookie-forwarding fetch helpers for reads and client mutation helpers for organization name updates.

**Tech Stack:** Kotlin Spring Boot, Spring Security principal injection, JPA repositories, Flyway SQL migration, PostgreSQL/Testcontainers, Next.js App Router, React Server Components, TanStack Query provider, shadcn/ui, TypeScript.

---

## File Structure

Server work should happen in `/Users/kms/Desktop/realillust/realillust-server/.worktrees/default-organization-signup` unless the branch has already been merged into `main`.

Server files:

- Modify `src/main/resources/db/migration/V3__create_organizations.sql`: add `public_id varchar(32) not null unique` to `organizations`.
- Modify `src/main/kotlin/com/realillust/organization/domain/Organization.kt`: add `publicId`.
- Create `src/main/kotlin/com/realillust/organization/domain/OrganizationPublicIdGenerator.kt`: generate `org_` public ids.
- Modify `src/main/kotlin/com/realillust/organization/application/OrganizationRepository.kt`: add lookup/list/update contract methods.
- Modify `src/main/kotlin/com/realillust/organization/application/OrganizationMemberRepository.kt`: add member lookup and count contract methods.
- Modify `src/main/kotlin/com/realillust/organization/application/OrganizationEntitlementRepository.kt`: add entitlement lookup contract method.
- Create `src/main/kotlin/com/realillust/organization/application/dto/OrganizationSummaryResult.kt`.
- Create `src/main/kotlin/com/realillust/organization/application/dto/OrganizationDetailResult.kt`.
- Create `src/main/kotlin/com/realillust/organization/application/dto/OrganizationMemberResult.kt`.
- Create `src/main/kotlin/com/realillust/organization/application/exception/OrganizationNotFoundException.kt`.
- Create `src/main/kotlin/com/realillust/organization/application/exception/OrganizationForbiddenException.kt`.
- Modify `src/main/kotlin/com/realillust/organization/application/OrganizationService.kt`: add list/detail/members/update methods and authorization checks.
- Modify persistence adapter files under `src/main/kotlin/com/realillust/organization/infra/persistence/`: implement new repository methods.
- Modify `src/main/kotlin/com/realillust/common/presentation/GlobalExceptionHandler.kt`: map organization exceptions.
- Create `src/main/kotlin/com/realillust/organization/presentation/OrganizationV1Controller.kt`.
- Create presentation DTO files under `src/main/kotlin/com/realillust/organization/presentation/dto/`.
- Modify existing organization/auth tests and add controller/application tests with Korean test names.

Web work should happen in `/Users/kms/Desktop/realillust/realillust-web`.

Web files:

- Create `lib/organization/types.ts`: organization response and app error types.
- Create `lib/organization/server.ts`: SSR cookie-forwarding helpers.
- Create `lib/organization/api.ts`: client mutation helper for organization name update.
- Create `app/dashboard/page.tsx`: redirect to the first organization.
- Create `app/dashboard/[organizationPublicId]/layout.tsx`: dashboard shell with topbar/sidebar and onboarding gate.
- Create `app/dashboard/[organizationPublicId]/page.tsx`: overview.
- Create `app/dashboard/[organizationPublicId]/api-keys/page.tsx`: coming soon.
- Create `app/dashboard/[organizationPublicId]/webhooks/page.tsx`: coming soon.
- Create `app/dashboard/[organizationPublicId]/usage/page.tsx`: coming soon.
- Create `app/dashboard/[organizationPublicId]/members/page.tsx`: member list.
- Create `app/dashboard/[organizationPublicId]/settings/page.tsx`: settings page.
- Create `app/dashboard/[organizationPublicId]/settings/organization-settings-form.tsx`: client form for name update.
- Create shared dashboard components under `components/dashboard/` for shell, nav links, status cards, and coming soon panels.

## Task 1: Server Public ID Foundation

**Files:**
- Modify: `/Users/kms/Desktop/realillust/realillust-server/.worktrees/default-organization-signup/src/main/resources/db/migration/V3__create_organizations.sql`
- Modify: `/Users/kms/Desktop/realillust/realillust-server/.worktrees/default-organization-signup/src/main/kotlin/com/realillust/organization/domain/Organization.kt`
- Create: `/Users/kms/Desktop/realillust/realillust-server/.worktrees/default-organization-signup/src/main/kotlin/com/realillust/organization/domain/OrganizationPublicIdGenerator.kt`
- Modify: `/Users/kms/Desktop/realillust/realillust-server/.worktrees/default-organization-signup/src/main/kotlin/com/realillust/organization/application/OrganizationService.kt`
- Test: `/Users/kms/Desktop/realillust/realillust-server/.worktrees/default-organization-signup/src/test/kotlin/com/realillust/organization/application/OrganizationServiceTest.kt`
- Test: `/Users/kms/Desktop/realillust/realillust-server/.worktrees/default-organization-signup/src/test/kotlin/com/realillust/organization/infra/persistence/OrganizationRepositoryTest.kt`

- [ ] **Step 1: Write failing tests for public id generation and persistence**

In `OrganizationServiceTest`, extend the Korean test for default organization creation so it asserts the generated public id:

```kotlin
@Test
fun `기본 조직과 owner 멤버십 및 free entitlement를 생성한다`() {
    val organization = organizationService.createDefaultOrganizationForNewUser(
        userId = 1L,
        userName = "김민수",
    )

    assertThat(organization.name).isEqualTo("김민수's personal organization")
    assertThat(organization.publicId).startsWith("org_")
    assertThat(organization.publicId).hasSize(14)

    val members = organizationMemberRepository.findAllByOrganizationId(organization.id)
    assertThat(members).singleElement().satisfies { member ->
        assertThat(member.userId).isEqualTo(1L)
        assertThat(member.role).isEqualTo(OrganizationRole.OWNER)
    }

    val entitlement = organizationEntitlementRepository.findByOrganizationId(organization.id)
    assertThat(entitlement).isNotNull
    assertThat(entitlement!!.planCode).isEqualTo(PlanCode.FREE)
}
```

In `OrganizationRepositoryTest`, assert public id survives save/read:

```kotlin
@Test
fun `조직 멤버와 entitlement를 저장하고 조회한다`() {
    val organization = organizationRepository.save(
        Organization(
            publicId = "org_test123",
            name = "김민수's personal organization",
        ),
    )

    organizationMemberRepository.save(
        OrganizationMember(
            organizationId = organization.id,
            userId = 1L,
            role = OrganizationRole.OWNER,
        ),
    )

    organizationEntitlementRepository.save(
        OrganizationEntitlement(
            organizationId = organization.id,
            planCode = PlanCode.FREE,
        ),
    )

    val found = organizationRepository.findById(organization.id)

    assertThat(found).isNotNull
    assertThat(found!!.publicId).isEqualTo("org_test123")
    assertThat(found.name).isEqualTo("김민수's personal organization")
}
```

- [ ] **Step 2: Run tests to verify they fail**

Run:

```bash
rtk ./gradlew test --tests com.realillust.organization.application.OrganizationServiceTest --tests com.realillust.organization.infra.persistence.OrganizationRepositoryTest
```

Expected: FAIL because `Organization.publicId`, repository persistence, or generator does not exist yet.

- [ ] **Step 3: Add `public_id` to migration**

Change `V3__create_organizations.sql`:

```sql
create table organizations (
    id bigserial primary key,
    public_id varchar(32) not null unique,
    name varchar(255) not null,
    created_at timestamp with time zone not null,
    updated_at timestamp with time zone not null
);
```

- [ ] **Step 4: Update domain model and generator**

Update `Organization.kt` to include `publicId`:

```kotlin
data class Organization(
    val id: Long = 0,
    val publicId: String,
    val name: String,
    val createdAt: Instant? = null,
    val updatedAt: Instant? = null,
)
```

Create `OrganizationPublicIdGenerator.kt`:

```kotlin
package com.realillust.organization.domain

import java.security.SecureRandom
import org.springframework.stereotype.Component

@Component
class OrganizationPublicIdGenerator {
    private val random = SecureRandom()
    private val alphabet = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"

    fun generate(): String {
        val suffix = CharArray(10) {
            alphabet[random.nextInt(alphabet.length)]
        }.concatToString()

        return "org_$suffix"
    }
}
```

- [ ] **Step 5: Generate public id during default organization creation**

Inject `OrganizationPublicIdGenerator` into `OrganizationService` and save:

```kotlin
class OrganizationService(
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val organizationPublicIdGenerator: OrganizationPublicIdGenerator,
) {
    @Transactional
    fun createDefaultOrganizationForNewUser(userId: Long, userName: String): Organization {
        val organization = organizationRepository.save(
            Organization(
                publicId = organizationPublicIdGenerator.generate(),
                name = "$userName's personal organization",
            ),
        )
        // existing member and entitlement creation remains unchanged
    }
}
```

- [ ] **Step 6: Update persistence mapping**

In `OrganizationJpaRepository` entity/projection mapping, add `publicId` to entity property and domain conversion. The JPA column should be:

```kotlin
@Column(name = "public_id", nullable = false, unique = true, length = 32)
var publicId: String,
```

Ensure `toDomain()` returns `Organization(publicId = publicId, ...)` and `fromDomain()` stores `domain.publicId`.

- [ ] **Step 7: Run public id tests**

Run:

```bash
rtk ./gradlew test --tests com.realillust.organization.application.OrganizationServiceTest --tests com.realillust.organization.infra.persistence.OrganizationRepositoryTest
```

Expected: PASS.

- [ ] **Step 8: Commit**

```bash
rtk git add src/main/resources/db/migration/V3__create_organizations.sql src/main/kotlin/com/realillust/organization src/test/kotlin/com/realillust/organization
rtk git commit -m "feat: add organization public ids"
```

## Task 2: Server Organization Query and Authorization Service

**Files:**
- Modify: `/Users/kms/Desktop/realillust/realillust-server/.worktrees/default-organization-signup/src/main/kotlin/com/realillust/organization/application/OrganizationService.kt`
- Modify: `/Users/kms/Desktop/realillust/realillust-server/.worktrees/default-organization-signup/src/main/kotlin/com/realillust/organization/application/OrganizationRepository.kt`
- Modify: `/Users/kms/Desktop/realillust/realillust-server/.worktrees/default-organization-signup/src/main/kotlin/com/realillust/organization/application/OrganizationMemberRepository.kt`
- Modify: `/Users/kms/Desktop/realillust/realillust-server/.worktrees/default-organization-signup/src/main/kotlin/com/realillust/organization/application/OrganizationEntitlementRepository.kt`
- Create: application DTO and exception files listed in File Structure
- Modify: persistence implementations
- Test: `/Users/kms/Desktop/realillust/realillust-server/.worktrees/default-organization-signup/src/test/kotlin/com/realillust/organization/application/OrganizationServiceDashboardTest.kt`

- [ ] **Step 1: Write failing service tests with Korean names**

Create `OrganizationServiceDashboardTest.kt`. The test class must use constructor injection or `@Autowired` fields consistent with existing tests and define local helpers:

```kotlin
private fun createUser(email: String, name: String = "김민수"): User =
    userRepository.save(
        User(
            name = name,
            email = email,
            emailVerified = true,
            image = "https://example.com/$email.png",
        ),
    )

private fun createOrganizationFixture(
    user: User,
    publicId: String,
    name: String,
    role: OrganizationRole = OrganizationRole.OWNER,
): Organization {
    val organization = organizationRepository.save(
        Organization(
            publicId = publicId,
            name = name,
        ),
    )
    organizationMemberRepository.save(
        OrganizationMember(
            organizationId = organization.id,
            userId = user.id,
            role = role,
        ),
    )
    organizationEntitlementRepository.save(
        OrganizationEntitlement(
            organizationId = organization.id,
            planCode = PlanCode.FREE,
        ),
    )
    return organization
}
```

Write these test methods:

- `내 조직 목록을 조회한다`: create one user and two organizations with `publicId = "org_first111"` and `"org_second22"`; call `getMyOrganizations(user.id)`; assert size `2`, first `publicId`, role `OWNER`, planCode `FREE`.
- `멤버는 조직 상세를 조회한다`: create one user and one organization; call `getOrganizationDetail(user.id, "org_detail11")`; assert `publicId`, `name`, `role`, `planCode`, and `memberCount == 1L`.
- `멤버가 아니면 조직 상세 조회에서 찾을 수 없음으로 처리한다`: create owner and another user; call `getOrganizationDetail(otherUser.id, publicId)`; assert `OrganizationNotFoundException`.
- `조직 멤버 목록을 조회한다`: create owner and organization; call `getOrganizationMembers(owner.id, publicId)`; assert one member with owner `userId`, `name`, `email`, `image`, `role`, and non-null `joinedAt`.
- `owner는 조직 이름을 수정한다`: call `updateOrganizationName(owner.id, publicId, "Realillust API Lab")`; assert returned name changed and returned `publicId` unchanged.
- `owner가 아니면 조직 이름 수정이 거부된다`: if `OrganizationRole` only has `OWNER`, add `MEMBER` to the enum for authorization fixture support; create fixture with role `MEMBER`; call `updateOrganizationName(memberUser.id, publicId, "Nope")`; assert `OrganizationForbiddenException`.

- [ ] **Step 2: Run tests to verify they fail**

Run:

```bash
rtk ./gradlew test --tests com.realillust.organization.application.OrganizationServiceDashboardTest
```

Expected: FAIL because DTOs, exceptions, repository methods, and service methods do not exist.

- [ ] **Step 3: Add DTOs and exceptions**

Create:

```kotlin
data class OrganizationSummaryResult(
    val publicId: String,
    val name: String,
    val role: OrganizationRole,
    val planCode: PlanCode,
)
```

```kotlin
data class OrganizationDetailResult(
    val publicId: String,
    val name: String,
    val role: OrganizationRole,
    val planCode: PlanCode,
    val memberCount: Long,
)
```

```kotlin
data class OrganizationMemberResult(
    val userId: Long,
    val name: String?,
    val email: String?,
    val image: String?,
    val role: OrganizationRole,
    val joinedAt: Instant,
)
```

```kotlin
class OrganizationNotFoundException : BaseException("Organization not found.")
class OrganizationForbiddenException : BaseException("Organization permission denied.")
```

- [ ] **Step 4: Extend repository contracts**

Add these methods:

```kotlin
interface OrganizationRepository {
    fun save(organization: Organization): Organization
    fun findById(id: Long): Organization?
    fun findByPublicId(publicId: String): Organization?
}
```

```kotlin
interface OrganizationMemberRepository {
    fun save(member: OrganizationMember): OrganizationMember
    fun findAllByOrganizationId(organizationId: Long): List<OrganizationMember>
    fun findByOrganizationIdAndUserId(organizationId: Long, userId: Long): OrganizationMember?
    fun findAllByUserId(userId: Long): List<OrganizationMember>
    fun countByOrganizationId(organizationId: Long): Long
}
```

```kotlin
interface OrganizationEntitlementRepository {
    fun save(entitlement: OrganizationEntitlement): OrganizationEntitlement
    fun findByOrganizationId(organizationId: Long): OrganizationEntitlement?
}
```

- [ ] **Step 5: Implement repository methods**

Add Spring Data methods to JPA repositories:

```kotlin
fun findByPublicId(publicId: String): OrganizationEntity?
fun findAllByUserIdOrderByCreatedAtAsc(userId: Long): List<OrganizationMemberEntity>
fun findByOrganizationIdAndUserId(organizationId: Long, userId: Long): OrganizationMemberEntity?
fun countByOrganizationId(organizationId: Long): Long
fun findByOrganizationId(organizationId: Long): OrganizationEntitlementEntity?
```

Wire them through repository implementations with domain conversion.

- [ ] **Step 6: Implement service query/update methods**

Add:

```kotlin
@Transactional(readOnly = true)
fun getMyOrganizations(userId: Long): List<OrganizationSummaryResult>

@Transactional(readOnly = true)
fun getOrganizationDetail(userId: Long, publicId: String): OrganizationDetailResult

@Transactional(readOnly = true)
fun getOrganizationMembers(userId: Long, publicId: String): List<OrganizationMemberResult>

@Transactional
fun updateOrganizationName(userId: Long, publicId: String, name: String): OrganizationDetailResult
```

Implementation rules:

- Resolve organization by `publicId`, else throw `OrganizationNotFoundException`.
- Resolve current user's membership, else throw `OrganizationNotFoundException`.
- For update, require `role == OrganizationRole.OWNER`, else throw `OrganizationForbiddenException`.
- Validate `name.isNotBlank()` and `name.length <= 255`, else throw `BaseException("Organization name is invalid.")`.
- Resolve entitlement with default failure as `OrganizationNotFoundException` because dashboard requires an entitlement.
- Count members with repository count method.

- [ ] **Step 7: Run service tests**

Run:

```bash
rtk ./gradlew test --tests com.realillust.organization.application.OrganizationServiceDashboardTest
```

Expected: PASS.

- [ ] **Step 8: Commit**

```bash
rtk git add src/main/kotlin/com/realillust/organization src/test/kotlin/com/realillust/organization
rtk git commit -m "feat: add organization dashboard service"
```

## Task 3: Server Organization REST API

**Files:**
- Create: `/Users/kms/Desktop/realillust/realillust-server/.worktrees/default-organization-signup/src/main/kotlin/com/realillust/organization/presentation/OrganizationV1Controller.kt`
- Create: presentation DTO files under `/Users/kms/Desktop/realillust/realillust-server/.worktrees/default-organization-signup/src/main/kotlin/com/realillust/organization/presentation/dto/`
- Modify: `/Users/kms/Desktop/realillust/realillust-server/.worktrees/default-organization-signup/src/main/kotlin/com/realillust/common/presentation/GlobalExceptionHandler.kt`
- Test: `/Users/kms/Desktop/realillust/realillust-server/.worktrees/default-organization-signup/src/test/kotlin/com/realillust/organization/presentation/OrganizationE2eTest.kt`

- [ ] **Step 1: Write failing E2E tests with Korean names**

Create `OrganizationE2eTest.kt`. Use `AbstractE2eTest`, `RestAssured`, `TokenProvider`, `AuthProperties`, and the same access-token cookie pattern as `AuthE2eTest`:

```kotlin
private fun accessTokenFor(user: User): String = tokenProvider.issueAccessToken(user.id).token
```

Use local fixture helpers equivalent to the service test helpers. Write these E2E tests:

- `내 조직 목록을 조회한다`: authenticated owner calls `GET /v1/organizations`; expect HTTP 200, `success == true`, `data[0].publicId == "org_e2elist1"`, `data[0].role == "OWNER"`, `data[0].planCode == "FREE"`.
- `조직 상세를 조회한다`: authenticated owner calls `GET /v1/organizations/org_e2edetail`; expect HTTP 200 and `data.memberCount == 1`.
- `권한 없는 조직 상세 조회는 찾을 수 없음으로 응답한다`: another authenticated user calls owner organization detail; expect HTTP 404 and `success == false`.
- `조직 멤버 목록을 조회한다`: authenticated owner calls `GET /v1/organizations/{publicId}/members`; expect HTTP 200 and first member email equals seeded email.
- `owner는 조직 이름을 수정한다`: authenticated owner sends `PATCH /v1/organizations/{publicId}` with JSON `{ "name": "Realillust API Lab" }`; expect HTTP 200 and response data name changed.
- `owner가 아닌 사용자의 조직 이름 수정은 거부된다`: authenticated user with `OrganizationRole.MEMBER` sends patch; expect HTTP 403.

- [ ] **Step 2: Run E2E tests to verify they fail**

Run:

```bash
rtk ./gradlew test --tests com.realillust.organization.presentation.OrganizationE2eTest
```

Expected: FAIL because controller and exception mapping do not exist.

- [ ] **Step 3: Add presentation DTOs**

Create DTOs:

```kotlin
data class OrganizationResponse(
    val publicId: String,
    val name: String,
    val role: OrganizationRole,
    val planCode: PlanCode,
    val memberCount: Long? = null,
)
```

```kotlin
data class OrganizationMemberResponse(
    val userId: Long,
    val name: String?,
    val email: String?,
    val image: String?,
    val role: OrganizationRole,
    val joinedAt: Instant,
)
```

```kotlin
data class UpdateOrganizationRequest(
    @field:NotBlank
    @field:Size(max = 255)
    val name: String,
)
```

- [ ] **Step 4: Add controller**

Create `OrganizationV1Controller`:

```kotlin
@RestController
@RequestMapping("/v1/organizations")
class OrganizationV1Controller(private val organizationService: OrganizationService) {

    @GetMapping
    fun list(@AuthenticationPrincipal principal: UserPrincipal): ResponseEntity<AppResponse<List<OrganizationResponse>>> {
        val result = organizationService.getMyOrganizations(principal.userId)
            .map { OrganizationResponse(it.publicId, it.name, it.role, it.planCode) }

        return ResponseEntity.ok(AppResponse.success(result))
    }

    @GetMapping("/{publicId}")
    fun detail(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable publicId: String,
    ): ResponseEntity<AppResponse<OrganizationResponse>> {
        val result = organizationService.getOrganizationDetail(principal.userId, publicId)

        return ResponseEntity.ok(
            AppResponse.success(
                OrganizationResponse(result.publicId, result.name, result.role, result.planCode, result.memberCount),
            ),
        )
    }

    @GetMapping("/{publicId}/members")
    fun members(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable publicId: String,
    ): ResponseEntity<AppResponse<List<OrganizationMemberResponse>>> {
        val result = organizationService.getOrganizationMembers(principal.userId, publicId)
            .map { OrganizationMemberResponse(it.userId, it.name, it.email, it.image, it.role, it.joinedAt) }

        return ResponseEntity.ok(AppResponse.success(result))
    }

    @PatchMapping("/{publicId}")
    fun update(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable publicId: String,
        @Valid @RequestBody request: UpdateOrganizationRequest,
    ): ResponseEntity<AppResponse<OrganizationResponse>> {
        val result = organizationService.updateOrganizationName(principal.userId, publicId, request.name)

        return ResponseEntity.ok(
            AppResponse.success(
                OrganizationResponse(result.publicId, result.name, result.role, result.planCode, result.memberCount),
            ),
        )
    }
}
```

- [ ] **Step 5: Map exceptions**

In `GlobalExceptionHandler`, add:

```kotlin
is OrganizationNotFoundException -> AppErrorType.NOT_FOUND
is OrganizationForbiddenException -> AppErrorType.FORBIDDEN
```

- [ ] **Step 6: Run E2E tests**

Run:

```bash
rtk ./gradlew test --tests com.realillust.organization.presentation.OrganizationE2eTest
```

Expected: PASS.

- [ ] **Step 7: Commit**

```bash
rtk git add src/main/kotlin/com/realillust/organization src/main/kotlin/com/realillust/common/presentation/GlobalExceptionHandler.kt src/test/kotlin/com/realillust/organization
rtk git commit -m "feat: expose organization dashboard api"
```

## Task 4: Web Organization API Helpers

**Files:**
- Create: `/Users/kms/Desktop/realillust/realillust-web/lib/organization/types.ts`
- Create: `/Users/kms/Desktop/realillust/realillust-web/lib/organization/server.ts`
- Create: `/Users/kms/Desktop/realillust/realillust-web/lib/organization/api.ts`

- [ ] **Step 1: Add organization types**

Create:

```ts
import type { AppResponse } from "@/lib/auth/types";

export type OrganizationRole = "OWNER" | "MEMBER";
export type PlanCode = "FREE";

export type OrganizationSummary = {
  publicId: string;
  name: string;
  role: OrganizationRole;
  planCode: PlanCode;
};

export type OrganizationDetail = OrganizationSummary & {
  memberCount: number;
};

export type OrganizationMember = {
  userId: number;
  name: string | null;
  email: string | null;
  image: string | null;
  role: OrganizationRole;
  joinedAt: string;
};

export class OrganizationApiError extends Error {
  constructor(
    message: string,
    public readonly status: number,
    public readonly code?: string
  ) {
    super(message);
    this.name = "OrganizationApiError";
  }
}

export type OrganizationAppResponse<T> = AppResponse<T>;
```

- [ ] **Step 2: Add server helpers**

Create `server.ts` using the same cookie forwarding pattern as `lib/auth/server.ts`:

```ts
import { cookies } from "next/headers";
import { cache } from "react";

import type { AppResponse } from "@/lib/auth/types";
import {
  OrganizationApiError,
  type OrganizationDetail,
  type OrganizationMember,
  type OrganizationSummary,
} from "@/lib/organization/types";

const apiBaseUrl = process.env.NEXT_PUBLIC_API_BASE_URL ?? "";

function buildServerApiUrl(path: string) {
  if (!apiBaseUrl) return null;
  return new URL(path, apiBaseUrl).toString();
}

async function cookieHeader() {
  return (await cookies())
    .getAll()
    .map((cookie) => `${cookie.name}=${cookie.value}`)
    .join("; ");
}

async function getServerData<T>(path: string): Promise<T> {
  const url = buildServerApiUrl(path);
  if (!url) throw new OrganizationApiError("API server is not configured.", 503);

  const response = await fetch(url, {
    method: "GET",
    headers: { Cookie: await cookieHeader() },
    credentials: "include",
    cache: "no-store",
  });

  const body = (await response.json()) as AppResponse<T>;

  if (!response.ok || !body.success || body.data === null) {
    throw new OrganizationApiError(
      body.error?.message ?? "Organization request failed.",
      response.status,
      body.error?.code
    );
  }

  return body.data;
}

export const getOrganizationsForSsr = cache(() =>
  getServerData<OrganizationSummary[]>("/v1/organizations")
);

export const getOrganizationForSsr = cache((publicId: string) =>
  getServerData<OrganizationDetail>(`/v1/organizations/${publicId}`)
);

export const getOrganizationMembersForSsr = cache((publicId: string) =>
  getServerData<OrganizationMember[]>(`/v1/organizations/${publicId}/members`)
);
```

- [ ] **Step 3: Add client update helper**

Create `api.ts`:

```ts
import { apiFetch } from "@/lib/api/fetcher";
import type { AppResponse } from "@/lib/auth/types";
import type { OrganizationDetail } from "@/lib/organization/types";

export async function updateOrganizationName(publicId: string, name: string) {
  const response = await apiFetch<AppResponse<OrganizationDetail>>(
    `/v1/organizations/${publicId}`,
    {
      method: "PATCH",
      data: { name },
    }
  );

  if (!response.success || response.data === null) {
    throw response.error ?? new Error("Organization update failed.");
  }

  return response.data;
}
```

- [ ] **Step 4: Run type check**

Run:

```bash
rtk pnpm typecheck
```

If the project has no `typecheck` script, run:

```bash
rtk pnpm exec tsc --noEmit
```

Expected: PASS or only unrelated pre-existing failures.

- [ ] **Step 5: Commit**

```bash
rtk git add lib/organization
rtk git commit -m "feat: add organization api helpers"
```

## Task 5: Web Dashboard Layout and Routing

**Files:**
- Create: `/Users/kms/Desktop/realillust/realillust-web/app/dashboard/page.tsx`
- Create: `/Users/kms/Desktop/realillust/realillust-web/app/dashboard/[organizationPublicId]/layout.tsx`
- Create: `/Users/kms/Desktop/realillust/realillust-web/components/dashboard/dashboard-shell.tsx`
- Create: `/Users/kms/Desktop/realillust/realillust-web/components/dashboard/dashboard-sidebar.tsx`
- Create: `/Users/kms/Desktop/realillust/realillust-web/components/dashboard/dashboard-auth-required.tsx`

- [ ] **Step 1: Create `/dashboard` redirect page**

Implement:

```tsx
import { redirect } from "next/navigation";

import { GoogleLoginButton } from "@/components/auth/google-login-button";
import { getOrganizationsForSsr, OrganizationApiError } from "@/lib/organization/server";

export default async function DashboardIndexPage() {
  try {
    const organizations = await getOrganizationsForSsr();
    const firstOrganization = organizations[0];

    if (firstOrganization) {
      redirect(`/dashboard/${firstOrganization.publicId}`);
    }

    return <div>조직을 찾을 수 없습니다.</div>;
  } catch (error) {
    if (error instanceof OrganizationApiError && error.status === 401) {
      return (
        <main className="flex min-h-screen items-center justify-center bg-[var(--clay-canvas)] p-6">
          <div className="max-w-sm rounded-2xl border border-[var(--clay-hairline)] bg-[var(--clay-surface-card)] p-6">
            <h1 className="text-xl font-semibold">로그인이 필요합니다</h1>
            <p className="mt-2 text-sm text-[var(--clay-muted)]">
              Dashboard를 보려면 Google 계정으로 로그인해 주세요.
            </p>
            <div className="mt-5">
              <GoogleLoginButton />
            </div>
          </div>
        </main>
      );
    }

    throw error;
  }
}
```

If `OrganizationApiError` is not exported from `server.ts`, re-export it from `types.ts` and import from there.

- [ ] **Step 2: Create dashboard sidebar**

Implement `dashboard-sidebar.tsx` as a client component using `usePathname()` and links:

```tsx
"use client";

import Link from "next/link";
import { BarChart3, KeyRound, LayoutDashboard, Settings, Users, Webhook } from "lucide-react";
import { usePathname } from "next/navigation";

const items = [
  { label: "Overview", href: "", icon: LayoutDashboard },
  { label: "API Keys", href: "/api-keys", icon: KeyRound },
  { label: "Webhooks", href: "/webhooks", icon: Webhook },
  { label: "Usage", href: "/usage", icon: BarChart3 },
  { label: "Members", href: "/members", icon: Users },
  { label: "Settings", href: "/settings", icon: Settings },
];

export function DashboardSidebar({ organizationPublicId }: { organizationPublicId: string }) {
  const pathname = usePathname();
  const base = `/dashboard/${organizationPublicId}`;

  return (
    <aside className="hidden w-64 shrink-0 border-r border-[var(--clay-hairline)] bg-[var(--clay-surface-soft)] p-4 md:block">
      <nav className="space-y-1">
        {items.map((item) => {
          const href = `${base}${item.href}`;
          const active = pathname === href;
          const Icon = item.icon;

          return (
            <Link
              key={item.label}
              href={href}
              className={`flex items-center gap-3 rounded-xl px-3 py-2 text-sm font-semibold ${
                active ? "bg-[var(--clay-primary)] text-white" : "text-[var(--clay-muted)] hover:bg-[var(--clay-surface-card)]"
              }`}
            >
              <Icon className="size-4" />
              {item.label}
            </Link>
          );
        })}
      </nav>
    </aside>
  );
}
```

- [ ] **Step 3: Create dashboard shell**

Implement `dashboard-shell.tsx`:

```tsx
import Link from "next/link";

import { DashboardSidebar } from "@/components/dashboard/dashboard-sidebar";
import type { OrganizationDetail } from "@/lib/organization/types";

export function DashboardShell({
  organization,
  children,
}: {
  organization: OrganizationDetail;
  children: React.ReactNode;
}) {
  return (
    <div className="min-h-screen bg-[var(--clay-canvas)] text-[var(--clay-primary)]">
      <header className="sticky top-0 z-30 border-b border-[var(--clay-hairline)] bg-[var(--clay-canvas)]/90 backdrop-blur">
        <div className="flex h-16 items-center justify-between px-4 md:px-6">
          <Link href={`/dashboard/${organization.publicId}`} className="text-sm font-semibold">
            Realillust Dashboard
          </Link>
          <div className="max-w-[52vw] truncate rounded-full border border-[var(--clay-hairline)] bg-[var(--clay-surface-card)] px-3 py-1.5 text-xs font-semibold">
            {organization.name}
          </div>
        </div>
      </header>
      <div className="flex">
        <DashboardSidebar organizationPublicId={organization.publicId} />
        <main className="min-w-0 flex-1 p-4 md:p-8">{children}</main>
      </div>
    </div>
  );
}
```

- [ ] **Step 4: Create `[organizationPublicId]` layout with onboarding gate**

Implement:

```tsx
import { redirect } from "next/navigation";

import { GoogleLoginButton } from "@/components/auth/google-login-button";
import { DashboardShell } from "@/components/dashboard/dashboard-shell";
import { getCurrentUserForSsr } from "@/lib/auth/server";
import { getOrganizationForSsr } from "@/lib/organization/server";
import { OrganizationApiError } from "@/lib/organization/types";

export default async function OrganizationDashboardLayout({
  children,
  params,
}: {
  children: React.ReactNode;
  params: Promise<{ organizationPublicId: string }>;
}) {
  const user = await getCurrentUserForSsr();

  if (!user) {
    return (
      <main className="flex min-h-screen items-center justify-center bg-[var(--clay-canvas)] p-6">
        <div className="max-w-sm rounded-2xl border border-[var(--clay-hairline)] bg-[var(--clay-surface-card)] p-6">
          <h1 className="text-xl font-semibold">로그인이 필요합니다</h1>
          <p className="mt-2 text-sm text-[var(--clay-muted)]">
            Dashboard를 보려면 Google 계정으로 로그인해 주세요.
          </p>
          <div className="mt-5">
            <GoogleLoginButton />
          </div>
        </div>
      </main>
    );
  }

  if (!user.onboardingCompleted) {
    redirect("/onboarding");
  }

  const { organizationPublicId } = await params;

  try {
    const organization = await getOrganizationForSsr(organizationPublicId);
    return <DashboardShell organization={organization}>{children}</DashboardShell>;
  } catch (error) {
    if (error instanceof OrganizationApiError && error.status === 404) {
      return <div>조직을 찾을 수 없거나 접근 권한이 없습니다.</div>;
    }
    throw error;
  }
}
```

- [ ] **Step 5: Run type check**

Run:

```bash
rtk pnpm exec tsc --noEmit
```

Expected: PASS.

- [ ] **Step 6: Commit**

```bash
rtk git add app/dashboard components/dashboard
rtk git commit -m "feat: add dashboard shell"
```

## Task 6: Web Dashboard Pages

**Files:**
- Create: `/Users/kms/Desktop/realillust/realillust-web/app/dashboard/[organizationPublicId]/page.tsx`
- Create: `/Users/kms/Desktop/realillust/realillust-web/app/dashboard/[organizationPublicId]/api-keys/page.tsx`
- Create: `/Users/kms/Desktop/realillust/realillust-web/app/dashboard/[organizationPublicId]/webhooks/page.tsx`
- Create: `/Users/kms/Desktop/realillust/realillust-web/app/dashboard/[organizationPublicId]/usage/page.tsx`
- Create: `/Users/kms/Desktop/realillust/realillust-web/app/dashboard/[organizationPublicId]/members/page.tsx`
- Create: `/Users/kms/Desktop/realillust/realillust-web/app/dashboard/[organizationPublicId]/settings/page.tsx`
- Create: `/Users/kms/Desktop/realillust/realillust-web/app/dashboard/[organizationPublicId]/settings/organization-settings-form.tsx`
- Create: `/Users/kms/Desktop/realillust/realillust-web/components/dashboard/status-card.tsx`
- Create: `/Users/kms/Desktop/realillust/realillust-web/components/dashboard/coming-soon-panel.tsx`

- [ ] **Step 1: Add shared UI components**

Create `status-card.tsx`:

```tsx
export function StatusCard({
  label,
  value,
  description,
}: {
  label: string;
  value: string;
  description?: string;
}) {
  return (
    <section className="rounded-2xl border border-[var(--clay-hairline)] bg-[var(--clay-surface-card)] p-5">
      <p className="text-sm font-semibold text-[var(--clay-muted)]">{label}</p>
      <p className="mt-2 text-2xl font-semibold">{value}</p>
      {description ? <p className="mt-2 text-sm text-[var(--clay-muted)]">{description}</p> : null}
    </section>
  );
}
```

Create `coming-soon-panel.tsx`:

```tsx
import { Clock3 } from "lucide-react";

export function ComingSoonPanel({ title }: { title: string }) {
  return (
    <section className="rounded-2xl border border-dashed border-[var(--clay-hairline)] bg-[var(--clay-surface-soft)] p-8">
      <Clock3 className="size-5 text-[var(--clay-muted)]" />
      <h1 className="mt-4 text-2xl font-semibold">{title}</h1>
      <p className="mt-2 max-w-xl text-sm leading-6 text-[var(--clay-muted)]">
        이 영역은 곧 연결됩니다. 지금은 생성된 organization과 멤버 정보를 먼저 확인할 수 있습니다.
      </p>
    </section>
  );
}
```

- [ ] **Step 2: Implement overview page**

```tsx
import { ComingSoonPanel } from "@/components/dashboard/coming-soon-panel";
import { StatusCard } from "@/components/dashboard/status-card";
import { getOrganizationForSsr } from "@/lib/organization/server";

export default async function OrganizationOverviewPage({
  params,
}: {
  params: Promise<{ organizationPublicId: string }>;
}) {
  const { organizationPublicId } = await params;
  const organization = await getOrganizationForSsr(organizationPublicId);

  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-3xl font-semibold">Overview</h1>
        <p className="mt-2 text-sm text-[var(--clay-muted)]">API 사용 준비 상태를 확인합니다.</p>
      </div>
      <div className="grid gap-4 md:grid-cols-3">
        <StatusCard label="Plan" value={organization.planCode} />
        <StatusCard label="Members" value={String(organization.memberCount)} />
        <StatusCard label="Role" value={organization.role} />
      </div>
      <div className="grid gap-4 lg:grid-cols-3">
        <ComingSoonPanel title="API Keys" />
        <ComingSoonPanel title="Webhooks" />
        <ComingSoonPanel title="Usage" />
      </div>
    </div>
  );
}
```

- [ ] **Step 3: Implement coming soon pages**

Each page should render:

```tsx
import { ComingSoonPanel } from "@/components/dashboard/coming-soon-panel";

export default function ApiKeysPage() {
  return <ComingSoonPanel title="API Keys" />;
}
```

Use titles `Webhooks` and `Usage` for their pages.

- [ ] **Step 4: Implement members page**

```tsx
import { getOrganizationMembersForSsr } from "@/lib/organization/server";

export default async function MembersPage({
  params,
}: {
  params: Promise<{ organizationPublicId: string }>;
}) {
  const { organizationPublicId } = await params;
  const members = await getOrganizationMembersForSsr(organizationPublicId);

  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-3xl font-semibold">Members</h1>
        <p className="mt-2 text-sm text-[var(--clay-muted)]">현재 organization 멤버를 확인합니다.</p>
      </div>
      <section className="overflow-hidden rounded-2xl border border-[var(--clay-hairline)] bg-[var(--clay-surface-card)]">
        <div className="grid grid-cols-[1fr_120px_180px] gap-4 border-b border-[var(--clay-hairline)] px-5 py-3 text-sm font-semibold text-[var(--clay-muted)]">
          <span>Member</span>
          <span>Role</span>
          <span>Joined</span>
        </div>
        {members.map((member) => (
          <div key={member.userId} className="grid grid-cols-[1fr_120px_180px] gap-4 px-5 py-4 text-sm">
            <div className="min-w-0">
              <p className="truncate font-semibold">{member.name ?? member.email ?? "사용자"}</p>
              <p className="truncate text-[var(--clay-muted)]">{member.email ?? "이메일 없음"}</p>
            </div>
            <span>{member.role}</span>
            <span>{new Intl.DateTimeFormat("ko-KR").format(new Date(member.joinedAt))}</span>
          </div>
        ))}
      </section>
    </div>
  );
}
```

- [ ] **Step 5: Implement settings form**

Create client form:

```tsx
"use client";

import { useState, useTransition } from "react";
import { useRouter } from "next/navigation";

import { updateOrganizationName } from "@/lib/organization/api";
import type { OrganizationDetail } from "@/lib/organization/types";

export function OrganizationSettingsForm({ organization }: { organization: OrganizationDetail }) {
  const router = useRouter();
  const [name, setName] = useState(organization.name);
  const [error, setError] = useState<string | null>(null);
  const [isPending, startTransition] = useTransition();

  return (
    <form
      className="rounded-2xl border border-[var(--clay-hairline)] bg-[var(--clay-surface-card)] p-5"
      onSubmit={(event) => {
        event.preventDefault();
        setError(null);
        startTransition(async () => {
          try {
            await updateOrganizationName(organization.publicId, name);
            router.refresh();
          } catch {
            setError("조직 이름을 수정하지 못했습니다.");
          }
        });
      }}
    >
      <label className="text-sm font-semibold text-[var(--clay-muted)]" htmlFor="organization-name">
        Organization name
      </label>
      <div className="mt-2 flex gap-2">
        <input
          id="organization-name"
          value={name}
          onChange={(event) => setName(event.target.value)}
          className="h-11 min-w-0 flex-1 rounded-xl border border-[var(--clay-hairline)] bg-[var(--clay-canvas)] px-3 text-sm"
        />
        <button
          disabled={isPending || name.trim().length === 0}
          className="h-11 rounded-xl bg-[var(--clay-primary)] px-4 text-sm font-semibold text-white disabled:opacity-50"
        >
          Save
        </button>
      </div>
      {error ? <p className="mt-2 text-sm text-red-600">{error}</p> : null}
    </form>
  );
}
```

- [ ] **Step 6: Implement settings page**

```tsx
import { StatusCard } from "@/components/dashboard/status-card";
import { getOrganizationForSsr } from "@/lib/organization/server";
import { OrganizationSettingsForm } from "./organization-settings-form";

export default async function SettingsPage({
  params,
}: {
  params: Promise<{ organizationPublicId: string }>;
}) {
  const { organizationPublicId } = await params;
  const organization = await getOrganizationForSsr(organizationPublicId);

  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-3xl font-semibold">Settings</h1>
        <p className="mt-2 text-sm text-[var(--clay-muted)]">Organization 정보를 관리합니다.</p>
      </div>
      <OrganizationSettingsForm organization={organization} />
      <div className="grid gap-4 md:grid-cols-3">
        <StatusCard label="Public ID" value={organization.publicId} />
        <StatusCard label="Plan" value={organization.planCode} />
        <StatusCard label="Role" value={organization.role} />
      </div>
    </div>
  );
}
```

- [ ] **Step 7: Run checks**

Run:

```bash
rtk pnpm exec tsc --noEmit
rtk pnpm lint
```

Expected: PASS or only unrelated pre-existing failures.

- [ ] **Step 8: Commit**

```bash
rtk git add app/dashboard components/dashboard lib/organization
rtk git commit -m "feat: add organization dashboard pages"
```

## Task 7: Integrated Verification

**Files:**
- No planned source changes. Fix only failures caused by this feature.

- [ ] **Step 1: Run full server tests**

From `/Users/kms/Desktop/realillust/realillust-server/.worktrees/default-organization-signup`:

```bash
rtk ./gradlew test
```

Expected: PASS.

- [ ] **Step 2: Run server formatting check**

```bash
rtk ./gradlew spotlessCheck
```

Expected: Existing unrelated common/onboarding formatting failures may still appear. If failures are only unrelated pre-existing files, report them. If organization files fail, run `rtk ./gradlew spotlessApply` and commit only touched organization/dashboard files.

- [ ] **Step 3: Run web checks**

From `/Users/kms/Desktop/realillust/realillust-web`:

```bash
rtk pnpm exec tsc --noEmit
rtk pnpm lint
```

Expected: PASS or report pre-existing unrelated failures.

- [ ] **Step 4: Start servers for smoke test**

Start backend and frontend in separate sessions:

```bash
rtk ./gradlew bootRun
```

```bash
rtk pnpm dev
```

Use available local URLs from command output. Confirm `/dashboard` renders an auth-required state when logged out. If a seeded logged-in browser session exists, confirm `/dashboard` redirects to `/dashboard/{publicId}` and dashboard pages render.

- [ ] **Step 5: Final commits**

Commit any verification fixes:

```bash
rtk git status --short
rtk git add <changed-files>
rtk git commit -m "fix: stabilize organization dashboard"
```

If no files changed, do not create an empty commit.

## Self-Review Checklist

- Spec coverage:
  - `/dashboard/{organizationPublicId}` route structure: Tasks 5 and 6.
  - `organizations.public_id`: Task 1.
  - organization lookup/detail/members/update APIs: Tasks 2 and 3.
  - authorization and 404 hiding: Tasks 2 and 3.
  - SSR cookie forwarding and client mutation: Task 4.
  - coming soon pages: Task 6.
  - onboarding gate preservation: Task 5.
- Placeholder scan: execution steps contain concrete files, commands, assertions, and expected outcomes.
- Type consistency:
  - Server uses `publicId`, `OrganizationRole`, and `PlanCode`.
  - Web path param is `organizationPublicId`; server API path param is `publicId`.
  - Web reads use parsed `data` types; client update uses `AppResponse<OrganizationDetail>`.
