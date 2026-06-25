# Default Organization on Signup Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Create a default organization, owner membership, and FREE entitlement for each new Google OAuth signup inside the signup transaction.

**Architecture:** Add a focused `com.realillust.organization` package with JPA entities, repository ports, repository adapters, and an application service. `AuthService` will call `OrganizationService.createDefaultOrganizationForNewUser(...)` only in the new OAuth account branch, keeping the flow explicit and transactional.

**Tech Stack:** Kotlin 2.3, Spring Boot 4.1, Spring Data JPA, Flyway, PostgreSQL/Testcontainers, JUnit 5, AssertJ, MockK.

---

## File Structure

- Create `src/main/resources/db/migration/V3__create_organizations.sql`
  - Defines `organizations`, `organization_members`, and `organization_entitlements`.
- Create `src/main/kotlin/com/realillust/organization/domain/Organization.kt`
  - JPA entity for organization name and audit fields.
- Create `src/main/kotlin/com/realillust/organization/domain/OrganizationMember.kt`
  - JPA entity linking user and organization with a role.
- Create `src/main/kotlin/com/realillust/organization/domain/OrganizationRole.kt`
  - Enum with `OWNER`.
- Create `src/main/kotlin/com/realillust/organization/domain/OrganizationEntitlement.kt`
  - JPA entity linking organization and plan code.
- Create `src/main/kotlin/com/realillust/organization/domain/PlanCode.kt`
  - Enum with `FREE`.
- Create `src/main/kotlin/com/realillust/organization/application/OrganizationRepository.kt`
  - Port for saving and basic counting organizations in tests/service support.
- Create `src/main/kotlin/com/realillust/organization/application/OrganizationMemberRepository.kt`
  - Port for saving and querying memberships by user.
- Create `src/main/kotlin/com/realillust/organization/application/OrganizationEntitlementRepository.kt`
  - Port for saving and querying entitlement by organization.
- Create `src/main/kotlin/com/realillust/organization/application/OrganizationService.kt`
  - Creates the default organization, owner membership, and FREE entitlement.
- Create `src/main/kotlin/com/realillust/organization/infra/persistence/OrganizationJpaRepository.kt`
  - Spring Data repository for `Organization`.
- Create `src/main/kotlin/com/realillust/organization/infra/persistence/OrganizationMemberJpaRepository.kt`
  - Spring Data repository for `OrganizationMember`.
- Create `src/main/kotlin/com/realillust/organization/infra/persistence/OrganizationEntitlementJpaRepository.kt`
  - Spring Data repository for `OrganizationEntitlement`.
- Create `src/main/kotlin/com/realillust/organization/infra/persistence/OrganizationRepositoryImpl.kt`
  - Adapter for `OrganizationRepository`.
- Create `src/main/kotlin/com/realillust/organization/infra/persistence/OrganizationMemberRepositoryImpl.kt`
  - Adapter for `OrganizationMemberRepository`.
- Create `src/main/kotlin/com/realillust/organization/infra/persistence/OrganizationEntitlementRepositoryImpl.kt`
  - Adapter for `OrganizationEntitlementRepository`.
- Modify `src/main/kotlin/com/realillust/auth/application/AuthService.kt`
  - Inject `OrganizationService` and call it only when a new OAuth user/account is created.
- Create `src/test/kotlin/com/realillust/organization/infra/persistence/OrganizationRepositoryTest.kt`
  - Integration test for save/query behavior across organization, member, entitlement.
- Create `src/test/kotlin/com/realillust/organization/application/OrganizationServiceTest.kt`
  - Integration test for default organization creation.
- Create `src/test/kotlin/com/realillust/auth/application/AuthServiceOrganizationIntegrationTest.kt`
  - Integration tests for new signup creation, existing login no-op, and transaction rollback.

### Task 1: Add Organization Schema and Persistence Model

**Files:**
- Create: `src/main/resources/db/migration/V3__create_organizations.sql`
- Create: `src/main/kotlin/com/realillust/organization/domain/Organization.kt`
- Create: `src/main/kotlin/com/realillust/organization/domain/OrganizationMember.kt`
- Create: `src/main/kotlin/com/realillust/organization/domain/OrganizationRole.kt`
- Create: `src/main/kotlin/com/realillust/organization/domain/OrganizationEntitlement.kt`
- Create: `src/main/kotlin/com/realillust/organization/domain/PlanCode.kt`
- Create: `src/main/kotlin/com/realillust/organization/application/OrganizationRepository.kt`
- Create: `src/main/kotlin/com/realillust/organization/application/OrganizationMemberRepository.kt`
- Create: `src/main/kotlin/com/realillust/organization/application/OrganizationEntitlementRepository.kt`
- Create: `src/main/kotlin/com/realillust/organization/infra/persistence/OrganizationJpaRepository.kt`
- Create: `src/main/kotlin/com/realillust/organization/infra/persistence/OrganizationMemberJpaRepository.kt`
- Create: `src/main/kotlin/com/realillust/organization/infra/persistence/OrganizationEntitlementJpaRepository.kt`
- Create: `src/main/kotlin/com/realillust/organization/infra/persistence/OrganizationRepositoryImpl.kt`
- Create: `src/main/kotlin/com/realillust/organization/infra/persistence/OrganizationMemberRepositoryImpl.kt`
- Create: `src/main/kotlin/com/realillust/organization/infra/persistence/OrganizationEntitlementRepositoryImpl.kt`
- Test: `src/test/kotlin/com/realillust/organization/infra/persistence/OrganizationRepositoryTest.kt`

- [ ] **Step 1: Write the failing persistence test**

Create `src/test/kotlin/com/realillust/organization/infra/persistence/OrganizationRepositoryTest.kt`:

```kotlin
package com.realillust.organization.infra.persistence

import com.realillust.organization.application.OrganizationEntitlementRepository
import com.realillust.organization.application.OrganizationMemberRepository
import com.realillust.organization.application.OrganizationRepository
import com.realillust.organization.domain.Organization
import com.realillust.organization.domain.OrganizationEntitlement
import com.realillust.organization.domain.OrganizationMember
import com.realillust.organization.domain.OrganizationRole
import com.realillust.organization.domain.PlanCode
import com.realillust.support.AbstractIntegrationTest
import com.realillust.user.application.UserRepository
import com.realillust.user.domain.User
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class OrganizationRepositoryTest(
    private val userRepository: UserRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
) : AbstractIntegrationTest() {

    @Test
    fun `organization member and entitlement are persisted and queried`() {
        val user = userRepository.save(
            User(
                name = "Kim",
                email = "kim-org-repository@example.com",
                emailVerified = true,
                image = null,
            ),
        )
        val organization = organizationRepository.save(Organization(name = "Kim's personal organization"))

        organizationMemberRepository.save(
            OrganizationMember(
                organizationId = organization.id,
                userId = user.id,
                role = OrganizationRole.OWNER,
            ),
        )
        organizationEntitlementRepository.save(
            OrganizationEntitlement(
                organizationId = organization.id,
                planCode = PlanCode.FREE,
            ),
        )

        val memberships = organizationMemberRepository.findAllByUserId(user.id)
        val entitlement = organizationEntitlementRepository.findByOrganizationId(organization.id)

        assertThat(organizationRepository.count()).isEqualTo(1)
        assertThat(memberships).hasSize(1)
        assertThat(memberships.single().organizationId).isEqualTo(organization.id)
        assertThat(memberships.single().role).isEqualTo(OrganizationRole.OWNER)
        assertThat(entitlement).isNotNull
        assertThat(entitlement?.planCode).isEqualTo(PlanCode.FREE)
    }
}
```

- [ ] **Step 2: Run the test to verify it fails**

Run:

```bash
rtk ./gradlew test --tests com.realillust.organization.infra.persistence.OrganizationRepositoryTest
```

Expected: FAIL because the `com.realillust.organization` classes and repositories do not exist.

- [ ] **Step 3: Add the Flyway migration**

Create `src/main/resources/db/migration/V3__create_organizations.sql`:

```sql
create table organizations (
    id bigserial primary key,
    name varchar(255) not null,
    created_at timestamp with time zone not null,
    updated_at timestamp with time zone not null
);

create table organization_members (
    id bigserial primary key,
    organization_id bigint not null references organizations(id) on delete cascade,
    user_id bigint not null references users(id) on delete cascade,
    role varchar(50) not null,
    joined_at timestamp with time zone not null,
    created_at timestamp with time zone not null,
    updated_at timestamp with time zone not null,
    unique (organization_id, user_id)
);

create table organization_entitlements (
    id bigserial primary key,
    organization_id bigint not null references organizations(id) on delete cascade,
    plan_code varchar(50) not null,
    created_at timestamp with time zone not null,
    updated_at timestamp with time zone not null,
    unique (organization_id)
);
```

- [ ] **Step 4: Add organization domain entities and enums**

Create `src/main/kotlin/com/realillust/organization/domain/OrganizationRole.kt`:

```kotlin
package com.realillust.organization.domain

enum class OrganizationRole {
    OWNER
}
```

Create `src/main/kotlin/com/realillust/organization/domain/PlanCode.kt`:

```kotlin
package com.realillust.organization.domain

enum class PlanCode {
    FREE
}
```

Create `src/main/kotlin/com/realillust/organization/domain/Organization.kt`:

```kotlin
package com.realillust.organization.domain

import com.realillust.common.infra.persistence.AuditableEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table

@Entity
@Table(name = "organizations")
class Organization(
    @Column(nullable = false)
    val name: String,
) : AuditableEntity() {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0L
}
```

Create `src/main/kotlin/com/realillust/organization/domain/OrganizationMember.kt`:

```kotlin
package com.realillust.organization.domain

import com.realillust.common.infra.persistence.AuditableEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(name = "organization_members")
class OrganizationMember(
    @Column(nullable = false)
    val organizationId: Long,

    @Column(nullable = false)
    val userId: Long,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50)
    val role: OrganizationRole,

    @Column(nullable = false)
    val joinedAt: Instant = Instant.now(),
) : AuditableEntity() {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0L
}
```

Create `src/main/kotlin/com/realillust/organization/domain/OrganizationEntitlement.kt`:

```kotlin
package com.realillust.organization.domain

import com.realillust.common.infra.persistence.AuditableEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table

@Entity
@Table(name = "organization_entitlements")
class OrganizationEntitlement(
    @Column(nullable = false)
    val organizationId: Long,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50)
    val planCode: PlanCode,
) : AuditableEntity() {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0L
}
```

- [ ] **Step 5: Add repository ports**

Create `src/main/kotlin/com/realillust/organization/application/OrganizationRepository.kt`:

```kotlin
package com.realillust.organization.application

import com.realillust.organization.domain.Organization

interface OrganizationRepository {
    fun save(organization: Organization): Organization
    fun count(): Long
}
```

Create `src/main/kotlin/com/realillust/organization/application/OrganizationMemberRepository.kt`:

```kotlin
package com.realillust.organization.application

import com.realillust.organization.domain.OrganizationMember

interface OrganizationMemberRepository {
    fun save(member: OrganizationMember): OrganizationMember
    fun findAllByUserId(userId: Long): List<OrganizationMember>
}
```

Create `src/main/kotlin/com/realillust/organization/application/OrganizationEntitlementRepository.kt`:

```kotlin
package com.realillust.organization.application

import com.realillust.organization.domain.OrganizationEntitlement

interface OrganizationEntitlementRepository {
    fun save(entitlement: OrganizationEntitlement): OrganizationEntitlement
    fun findByOrganizationId(organizationId: Long): OrganizationEntitlement?
}
```

- [ ] **Step 6: Add Spring Data repositories and adapters**

Create `src/main/kotlin/com/realillust/organization/infra/persistence/OrganizationJpaRepository.kt`:

```kotlin
package com.realillust.organization.infra.persistence

import com.realillust.organization.domain.Organization
import org.springframework.data.jpa.repository.JpaRepository

interface OrganizationJpaRepository : JpaRepository<Organization, Long>
```

Create `src/main/kotlin/com/realillust/organization/infra/persistence/OrganizationMemberJpaRepository.kt`:

```kotlin
package com.realillust.organization.infra.persistence

import com.realillust.organization.domain.OrganizationMember
import org.springframework.data.jpa.repository.JpaRepository

interface OrganizationMemberJpaRepository : JpaRepository<OrganizationMember, Long> {
    fun findAllByUserId(userId: Long): List<OrganizationMember>
}
```

Create `src/main/kotlin/com/realillust/organization/infra/persistence/OrganizationEntitlementJpaRepository.kt`:

```kotlin
package com.realillust.organization.infra.persistence

import com.realillust.organization.domain.OrganizationEntitlement
import org.springframework.data.jpa.repository.JpaRepository

interface OrganizationEntitlementJpaRepository : JpaRepository<OrganizationEntitlement, Long> {
    fun findByOrganizationId(organizationId: Long): OrganizationEntitlement?
}
```

Create `src/main/kotlin/com/realillust/organization/infra/persistence/OrganizationRepositoryImpl.kt`:

```kotlin
package com.realillust.organization.infra.persistence

import com.realillust.organization.application.OrganizationRepository
import com.realillust.organization.domain.Organization
import org.springframework.stereotype.Repository

@Repository
class OrganizationRepositoryImpl(
    private val organizationJpaRepository: OrganizationJpaRepository,
) : OrganizationRepository {
    override fun save(organization: Organization): Organization =
        organizationJpaRepository.save(organization)

    override fun count(): Long = organizationJpaRepository.count()
}
```

Create `src/main/kotlin/com/realillust/organization/infra/persistence/OrganizationMemberRepositoryImpl.kt`:

```kotlin
package com.realillust.organization.infra.persistence

import com.realillust.organization.application.OrganizationMemberRepository
import com.realillust.organization.domain.OrganizationMember
import org.springframework.stereotype.Repository

@Repository
class OrganizationMemberRepositoryImpl(
    private val organizationMemberJpaRepository: OrganizationMemberJpaRepository,
) : OrganizationMemberRepository {
    override fun save(member: OrganizationMember): OrganizationMember =
        organizationMemberJpaRepository.save(member)

    override fun findAllByUserId(userId: Long): List<OrganizationMember> =
        organizationMemberJpaRepository.findAllByUserId(userId)
}
```

Create `src/main/kotlin/com/realillust/organization/infra/persistence/OrganizationEntitlementRepositoryImpl.kt`:

```kotlin
package com.realillust.organization.infra.persistence

import com.realillust.organization.application.OrganizationEntitlementRepository
import com.realillust.organization.domain.OrganizationEntitlement
import org.springframework.stereotype.Repository

@Repository
class OrganizationEntitlementRepositoryImpl(
    private val organizationEntitlementJpaRepository: OrganizationEntitlementJpaRepository,
) : OrganizationEntitlementRepository {
    override fun save(entitlement: OrganizationEntitlement): OrganizationEntitlement =
        organizationEntitlementJpaRepository.save(entitlement)

    override fun findByOrganizationId(organizationId: Long): OrganizationEntitlement? =
        organizationEntitlementJpaRepository.findByOrganizationId(organizationId)
}
```

- [ ] **Step 7: Run the persistence test**

Run:

```bash
rtk ./gradlew test --tests com.realillust.organization.infra.persistence.OrganizationRepositoryTest
```

Expected: PASS.

- [ ] **Step 8: Commit Task 1**

```bash
rtk git add src/main/resources/db/migration/V3__create_organizations.sql src/main/kotlin/com/realillust/organization src/test/kotlin/com/realillust/organization/infra/persistence/OrganizationRepositoryTest.kt
rtk git commit -m "feat: add organization persistence"
```

### Task 2: Add Organization Service

**Files:**
- Create: `src/main/kotlin/com/realillust/organization/application/OrganizationService.kt`
- Test: `src/test/kotlin/com/realillust/organization/application/OrganizationServiceTest.kt`

- [ ] **Step 1: Write the failing service integration test**

Create `src/test/kotlin/com/realillust/organization/application/OrganizationServiceTest.kt`:

```kotlin
package com.realillust.organization.application

import com.realillust.organization.domain.OrganizationRole
import com.realillust.organization.domain.PlanCode
import com.realillust.support.AbstractIntegrationTest
import com.realillust.user.application.UserRepository
import com.realillust.user.domain.User
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class OrganizationServiceTest(
    private val userRepository: UserRepository,
    private val organizationService: OrganizationService,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
) : AbstractIntegrationTest() {

    @Test
    fun `creates default organization owner membership and free entitlement`() {
        val user = userRepository.save(
            User(
                name = "Signup User",
                email = "signup-user@example.com",
                emailVerified = true,
                image = null,
            ),
        )

        val organization = organizationService.createDefaultOrganizationForNewUser(
            userId = user.id,
            userName = user.name,
        )

        val memberships = organizationMemberRepository.findAllByUserId(user.id)
        val entitlement = organizationEntitlementRepository.findByOrganizationId(organization.id)

        assertThat(organization.name).isEqualTo("Signup User's personal organization")
        assertThat(memberships).hasSize(1)
        assertThat(memberships.single().organizationId).isEqualTo(organization.id)
        assertThat(memberships.single().role).isEqualTo(OrganizationRole.OWNER)
        assertThat(entitlement).isNotNull
        assertThat(entitlement?.planCode).isEqualTo(PlanCode.FREE)
    }
}
```

- [ ] **Step 2: Run the test to verify it fails**

Run:

```bash
rtk ./gradlew test --tests com.realillust.organization.application.OrganizationServiceTest
```

Expected: FAIL because `OrganizationService` does not exist.

- [ ] **Step 3: Implement OrganizationService**

Create `src/main/kotlin/com/realillust/organization/application/OrganizationService.kt`:

```kotlin
package com.realillust.organization.application

import com.realillust.organization.domain.Organization
import com.realillust.organization.domain.OrganizationEntitlement
import com.realillust.organization.domain.OrganizationMember
import com.realillust.organization.domain.OrganizationRole
import com.realillust.organization.domain.PlanCode
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class OrganizationService(
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
) {

    @Transactional
    fun createDefaultOrganizationForNewUser(userId: Long, userName: String): Organization {
        val organization = organizationRepository.save(
            Organization(name = "$userName's personal organization"),
        )

        organizationMemberRepository.save(
            OrganizationMember(
                organizationId = organization.id,
                userId = userId,
                role = OrganizationRole.OWNER,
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
}
```

- [ ] **Step 4: Run the service test**

Run:

```bash
rtk ./gradlew test --tests com.realillust.organization.application.OrganizationServiceTest
```

Expected: PASS.

- [ ] **Step 5: Commit Task 2**

```bash
rtk git add src/main/kotlin/com/realillust/organization/application/OrganizationService.kt src/test/kotlin/com/realillust/organization/application/OrganizationServiceTest.kt
rtk git commit -m "feat: add default organization service"
```

### Task 3: Wire Organization Creation into OAuth Signup

**Files:**
- Modify: `src/main/kotlin/com/realillust/auth/application/AuthService.kt`
- Test: `src/test/kotlin/com/realillust/auth/application/AuthServiceOrganizationIntegrationTest.kt`

- [ ] **Step 1: Write the failing AuthService integration tests**

Create `src/test/kotlin/com/realillust/auth/application/AuthServiceOrganizationIntegrationTest.kt`:

```kotlin
package com.realillust.auth.application

import com.realillust.auth.domain.Account
import com.realillust.organization.application.OrganizationEntitlementRepository
import com.realillust.organization.application.OrganizationMemberRepository
import com.realillust.organization.application.OrganizationRepository
import com.realillust.organization.domain.OrganizationRole
import com.realillust.organization.domain.PlanCode
import com.realillust.support.AbstractIntegrationTest
import com.realillust.user.application.UserRepository
import com.realillust.user.domain.User
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.security.oauth2.core.user.DefaultOAuth2User
import org.springframework.security.oauth2.core.user.OAuth2User
import org.springframework.security.core.authority.SimpleGrantedAuthority

class AuthServiceOrganizationIntegrationTest(
    private val authService: AuthService,
    private val userRepository: UserRepository,
    private val accountRepository: AccountRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
) : AbstractIntegrationTest() {

    @Test
    fun `new oauth signup creates default organization in signup transaction`() {
        val result = authService.handleOAuth2Login(
            oauth2User = googleUser(
                sub = "google-new-org-user",
                email = "new-org-user@example.com",
                name = "New Org User",
            ),
            ipAddress = "127.0.0.1",
            userAgent = "test",
        )

        val memberships = organizationMemberRepository.findAllByUserId(result.user.id)
        val membership = memberships.single()
        val entitlement = organizationEntitlementRepository.findByOrganizationId(membership.organizationId)

        assertThat(organizationRepository.count()).isEqualTo(1)
        assertThat(membership.role).isEqualTo(OrganizationRole.OWNER)
        assertThat(entitlement).isNotNull
        assertThat(entitlement?.planCode).isEqualTo(PlanCode.FREE)
        assertThat(result.user.name).isEqualTo("New Org User")
    }

    @Test
    fun `existing oauth login does not create another organization`() {
        val user = userRepository.save(
            User(
                name = "Existing Org User",
                email = "existing-org-user@example.com",
                emailVerified = true,
                image = null,
            ),
        )
        accountRepository.save(
            Account(
                userId = user.id,
                providerId = "google",
                accountId = "google-existing-org-user",
            ),
        )

        authService.handleOAuth2Login(
            oauth2User = googleUser(
                sub = "google-existing-org-user",
                email = "existing-org-user@example.com",
                name = "Existing Org User Updated",
            ),
            ipAddress = "127.0.0.1",
            userAgent = "test",
        )

        assertThat(organizationRepository.count()).isZero()
        assertThat(organizationMemberRepository.findAllByUserId(user.id)).isEmpty()
    }

    private fun googleUser(sub: String, email: String, name: String): OAuth2User =
        DefaultOAuth2User(
            listOf(SimpleGrantedAuthority("ROLE_USER")),
            mapOf(
                "sub" to sub,
                "email" to email,
                "email_verified" to true,
                "name" to name,
                "picture" to "https://example.com/$sub.png",
            ),
            "sub",
        )
}
```

- [ ] **Step 2: Run the AuthService tests to verify the new signup test fails**

Run:

```bash
rtk ./gradlew test --tests com.realillust.auth.application.AuthServiceOrganizationIntegrationTest
```

Expected: FAIL because `AuthService` does not create an organization yet.

- [ ] **Step 3: Modify AuthService constructor and new-user branch**

Edit `src/main/kotlin/com/realillust/auth/application/AuthService.kt` to add the import:

```kotlin
import com.realillust.organization.application.OrganizationService
```

Change the constructor to include `OrganizationService`:

```kotlin
class AuthService(
    private val userRepository: UserRepository,
    private val accountRepository: AccountRepository,
    private val sessionRepository: SessionRepository,
    private val tokenProvider: TokenProvider,
    private val refreshTokenGenerator: RefreshTokenGenerator,
    private val authProperties: AuthProperties,
    private val organizationService: OrganizationService,
)
```

In the `isNewUser` branch, call the service after `Account` is saved and before returning `user`:

```kotlin
        val user = if (isNewUser) {
            val user = userRepository.save(
                User(
                    name = name,
                    email = email,
                    emailVerified = emailVerified,
                    image = image,
                ),
            )
            accountRepository.save(
                Account(
                    userId = user.id,
                    providerId = "google",
                    accountId = providerAccountId,
                ),
            )
            organizationService.createDefaultOrganizationForNewUser(
                userId = user.id,
                userName = user.name,
            )
            user
        } else {
```

- [ ] **Step 4: Run the AuthService integration tests**

Run:

```bash
rtk ./gradlew test --tests com.realillust.auth.application.AuthServiceOrganizationIntegrationTest
```

Expected: PASS.

- [ ] **Step 5: Run existing auth and onboarding tests**

Run:

```bash
rtk ./gradlew test --tests com.realillust.auth.presentation.AuthE2eTest --tests com.realillust.onboarding.presentation.OnboardingE2eTest
```

Expected: PASS. This verifies constructor wiring did not break app context startup for existing flows.

- [ ] **Step 6: Commit Task 3**

```bash
rtk git add src/main/kotlin/com/realillust/auth/application/AuthService.kt src/test/kotlin/com/realillust/auth/application/AuthServiceOrganizationIntegrationTest.kt
rtk git commit -m "feat: create organization during oauth signup"
```

### Task 4: Verify Signup Rollback on Organization Failure

**Files:**
- Create: `src/test/kotlin/com/realillust/auth/application/AuthServiceOrganizationRollbackTest.kt`

- [ ] **Step 1: Add a focused rollback test using a mocked OrganizationService**

Create `src/test/kotlin/com/realillust/auth/application/AuthServiceOrganizationRollbackTest.kt`:

```kotlin
package com.realillust.auth.application

import com.ninjasquad.springmockk.MockkBean
import com.realillust.organization.application.OrganizationService
import com.realillust.support.AbstractIntegrationTest
import com.realillust.user.infra.persistence.UserJpaRepository
import io.mockk.every
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.security.oauth2.core.user.DefaultOAuth2User
import org.springframework.security.oauth2.core.user.OAuth2User
import org.springframework.security.core.authority.SimpleGrantedAuthority

class AuthServiceOrganizationRollbackTest(
    private val authService: AuthService,
    private val userJpaRepository: UserJpaRepository,
) : AbstractIntegrationTest() {

    @MockkBean
    private lateinit var organizationService: OrganizationService

    @Test
    fun `new signup rolls back when default organization creation fails`() {
        every {
            organizationService.createDefaultOrganizationForNewUser(any(), any())
        } throws IllegalStateException("organization creation failed")

        assertThatThrownBy {
            authService.handleOAuth2Login(
                oauth2User = googleUser(
                    sub = "google-rollback-user",
                    email = "rollback-user@example.com",
                    name = "Rollback User",
                ),
                ipAddress = "127.0.0.1",
                userAgent = "test",
            )
        }.isInstanceOf(IllegalStateException::class.java)
            .hasMessage("organization creation failed")

        assertThat(userJpaRepository.findAll()).isEmpty()
    }

    private fun googleUser(sub: String, email: String, name: String): OAuth2User =
        DefaultOAuth2User(
            listOf(SimpleGrantedAuthority("ROLE_USER")),
            mapOf(
                "sub" to sub,
                "email" to email,
                "email_verified" to true,
                "name" to name,
                "picture" to "https://example.com/$sub.png",
            ),
            "sub",
        )
}
```

- [ ] **Step 2: Run the rollback test**

Run:

```bash
rtk ./gradlew test --tests com.realillust.auth.application.AuthServiceOrganizationRollbackTest
```

Expected: PASS. The test proves that an exception from default organization creation propagates through `AuthService.handleOAuth2Login(...)` and rolls back the newly inserted user row.

- [ ] **Step 3: Run the auth organization integration tests together**

Run:

```bash
rtk ./gradlew test --tests com.realillust.auth.application.AuthServiceOrganizationIntegrationTest --tests com.realillust.auth.application.AuthServiceOrganizationRollbackTest
```

Expected: PASS. Keep the `googleUser` helper local to each test class; two copies are acceptable and clearer than introducing a shared fixture for two call sites.

- [ ] **Step 4: Commit Task 4**

```bash
rtk git add src/test/kotlin/com/realillust/auth/application/AuthServiceOrganizationRollbackTest.kt
rtk git commit -m "test: cover organization signup rollback"
```

### Task 5: Full Verification

**Files:**
- No source changes expected.

- [ ] **Step 1: Run formatting check**

Run:

```bash
rtk ./gradlew spotlessCheck
```

Expected: PASS.

- [ ] **Step 2: Run the full test suite**

Run:

```bash
rtk ./gradlew test
```

Expected: PASS.

- [ ] **Step 3: Inspect git status**

Run:

```bash
rtk git status --short
```

Expected: no uncommitted files.

## Self-Review

- Spec coverage: The plan creates the three tables, excludes `type` and `created_by_user_id`, stores only `plan_code`, uses `PlanCode.FREE`, creates the organization only for new OAuth users, wires creation directly inside the signup transaction, and excludes controllers/API key/quota/webhook.
- Placeholder scan: No `TBD`, `TODO`, or undefined implementation steps remain.
- Type consistency: `OrganizationRole`, `PlanCode`, `OrganizationService.createDefaultOrganizationForNewUser(userId, userName)`, `organizationId`, `userId`, and `planCode` are named consistently across tasks.
