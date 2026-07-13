# Workspace Entity Encapsulation Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** `Workspace`를 private 생성자와 정적 팩토리로만 생성하고, 통합/E2E 테스트 이름이 테스트 대상 클래스명을 보존하도록 정리한다.

**Architecture:** JPA 컬럼은 private 생성자에 선언한 private 영속 필드에 매핑하고, 도메인 외부에는 읽기 전용 프로퍼티만 공개한다. 생성과 변경은 각각 `Workspace.create(...)`와 `update(...)`를 통과하며 동일한 정규화 규칙을 적용한다. Querydsl은 영속 필드 경로를 사용하되 application/presentation 계약은 유지한다.

**Tech Stack:** Kotlin, Spring Boot, Hibernate/JPA, Querydsl KSP, Kotest, JUnit 5, AssertJ, Gradle

## Global Constraints

- `Workspace`의 주 생성자는 `private`이다.
- 이름과 설명은 생성자에 선언된 private JPA 영속 필드로 보관한다.
- public/protected setter를 노출하지 않는다.
- 새 인스턴스는 `Workspace.create(name: String, description: String? = null)`로만 만든다.
- 통합 테스트는 테스트 대상 클래스명에 `IT`, E2E 테스트는 테스트 대상 클래스명에 `E2eTest`를 붙인다.
- 단위 테스트는 Kotest `DescribeSpec`, 통합/E2E 테스트는 JUnit 5 공통 추상 테스트 기반을 사용한다.
- 모든 테스트 명칭은 한글로 작성하고 JUnit 테스트에는 `@DisplayName`을 사용하지 않는다.
- 외부 API와 데이터베이스 스키마는 변경하지 않는다.

---

## File Structure

- `src/main/kotlin/com/heymoa/workspace/domain/Workspace.kt`: private 영속 필드, 읽기 전용 상태, 정적 팩토리, 정규화 불변식을 담당한다.
- `src/test/kotlin/com/heymoa/workspace/domain/WorkspaceTest.kt`: 팩토리 생성과 갱신 불변식을 검증한다.
- `src/main/kotlin/com/heymoa/auth/application/ProvisionGoogleUserHandler.kt`: Google 최초 가입 시 팩토리로 Workspace를 생성한다.
- `src/main/kotlin/com/heymoa/workspace/infra/persistence/WorkspaceQueryDaoImpl.kt`: Querydsl에서 실제 영속 필드 경로를 사용한다.
- `src/test/kotlin/com/heymoa/workspace/infra/persistence/WorkspaceQueryDaoIT.kt`: Querydsl/JPA 저장·조회 회귀를 검증한다.
- `src/test/kotlin/com/heymoa/workspace/presentation/api/WorkspaceControllerE2eTest.kt`: E2E 픽스처를 팩토리 생성 방식으로 전환한다.
- `src/test/kotlin/com/heymoa/auth/infra/persistence/AccountRepositoryIT.kt`: 통합 테스트 픽스처를 팩토리 생성 방식으로 전환한다.
- `src/test/kotlin/com/heymoa/auth/application/OAuth2LoginIT.kt`: 이름 변경 전 서비스 통합 테스트 파일이다.
- `src/test/kotlin/com/heymoa/auth/application/OAuth2LoginServiceIT.kt`: 이름 변경 후 서비스 통합 테스트 파일이다.
- `AGENTS.md`: 엔티티 생성·캡슐화와 테스트 대상 기반 명명 규칙을 기록한다.

### Task 1: Workspace 생성과 상태 캡슐화

**Files:**
- Modify: `src/test/kotlin/com/heymoa/workspace/domain/WorkspaceTest.kt`
- Modify: `src/main/kotlin/com/heymoa/workspace/domain/Workspace.kt`
- Modify: `src/main/kotlin/com/heymoa/auth/application/ProvisionGoogleUserHandler.kt`
- Modify: `src/main/kotlin/com/heymoa/workspace/infra/persistence/WorkspaceQueryDaoImpl.kt`
- Modify: `src/test/kotlin/com/heymoa/workspace/infra/persistence/WorkspaceQueryDaoIT.kt`
- Modify: `src/test/kotlin/com/heymoa/workspace/presentation/api/WorkspaceControllerE2eTest.kt`
- Modify: `src/test/kotlin/com/heymoa/auth/infra/persistence/AccountRepositoryIT.kt`

**Interfaces:**
- Produces: `Workspace.create(name: String, description: String? = null): Workspace`
- Produces: `Workspace.name: String` 읽기 전용 프로퍼티
- Produces: `Workspace.description: String?` 읽기 전용 프로퍼티
- Preserves: `Workspace.update(name: String, description: String?)`
- Preserves: `Workspace.defaultName(userName: String): String`

- [ ] **Step 1: 정적 팩토리 API를 요구하는 실패 테스트 작성**

`WorkspaceTest`의 직접 생성 호출을 `Workspace.create(...)`로 바꾸고 갱신 결과 검증을 추가한다.

```kotlin
class WorkspaceTest :
    DescribeSpec({
        describe("워크스페이스는") {
            it("정적 팩토리로 생성할 때 이름과 설명의 공백을 정규화한다") {
                val workspace = Workspace.create("  제품팀  ", "  회의 기록  ")

                workspace.name shouldBe "제품팀"
                workspace.description shouldBe "회의 기록"
            }

            it("빈 설명을 null로 정규화한다") {
                Workspace.create("제품팀", "   ").description.shouldBeNull()
            }

            it("빈 이름과 제한을 넘는 값을 거부한다") {
                shouldThrow<IllegalArgumentException> { Workspace.create("   ", null) }
                shouldThrow<IllegalArgumentException> { Workspace.create("가".repeat(101), null) }
                shouldThrow<IllegalArgumentException> { Workspace.create("제품팀", "가".repeat(1_001)) }
            }

            it("변경할 때 이름과 설명을 정규화한다") {
                val workspace = Workspace.create("기존 이름", "기존 설명")

                workspace.update("  새 이름  ", "   ")

                workspace.name shouldBe "새 이름"
                workspace.description.shouldBeNull()
            }

            it("긴 Google 표시 이름으로도 100자 이하 기본 이름을 만든다") {
                Workspace.defaultName("가".repeat(150)).length shouldBe 100
            }
        }
    })
```

- [ ] **Step 2: 테스트를 실행해 RED 확인**

Run: `rtk ./gradlew test --tests com.heymoa.workspace.domain.WorkspaceTest`

Expected: 컴파일이 `Unresolved reference: create`로 실패한다.

- [ ] **Step 3: private 생성자와 정적 팩토리 최소 구현**

`Workspace.kt`를 다음 구조로 변경한다. 컬럼 이름은 기존 스키마를 유지하고, 공개 프로퍼티는 private 영속 필드를 읽기만 한다.

```kotlin
@Entity
@Table(name = "workspaces")
class Workspace private constructor(
    @Column(name = "name", length = MAX_NAME_LENGTH, nullable = false)
    private var persistedName: String,
    @Column(name = "description", length = MAX_DESCRIPTION_LENGTH)
    private var persistedDescription: String?,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    val name: String
        get() = persistedName

    val description: String?
        get() = persistedDescription

    fun update(name: String, description: String?) {
        persistedName = normalizeName(name)
        persistedDescription = normalizeDescription(description)
    }

    companion object {
        const val MAX_NAME_LENGTH = 100
        const val MAX_DESCRIPTION_LENGTH = 1_000
        private const val DEFAULT_NAME_SUFFIX = "'s 워크스페이스"

        fun create(name: String, description: String? = null): Workspace =
            Workspace(
                persistedName = normalizeName(name),
                persistedDescription = normalizeDescription(description),
            )

        fun defaultName(userName: String): String =
            userName.trim().take(MAX_NAME_LENGTH - DEFAULT_NAME_SUFFIX.length) + DEFAULT_NAME_SUFFIX

        private fun normalizeName(value: String): String = value.trim().also {
            require(it.isNotEmpty() && it.length <= MAX_NAME_LENGTH) {
                "워크스페이스 이름은 1~100자여야 합니다."
            }
        }

        private fun normalizeDescription(value: String?): String? = value
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.also {
                require(it.length <= MAX_DESCRIPTION_LENGTH) {
                    "워크스페이스 설명은 1,000자 이하여야 합니다."
                }
            }
    }
}
```

- [ ] **Step 4: 모든 직접 생성 호출을 팩토리 호출로 전환**

다음 네 파일에서 엔티티 직접 생성만 `Workspace.create(...)`로 바꾼다.

```kotlin
// ProvisionGoogleUserHandler
val workspace = workspaceRepository.save(Workspace.create(Workspace.defaultName(command.name)))

// WorkspaceQueryDaoIT
val defaultWorkspace = workspaceJpaRepository.saveAndFlush(Workspace.create("기본 워크스페이스"))
val otherWorkspace = workspaceJpaRepository.saveAndFlush(Workspace.create("다른 워크스페이스", "설명"))
val outsiderWorkspace = workspaceJpaRepository.saveAndFlush(Workspace.create("외부 워크스페이스"))

// WorkspaceControllerE2eTest.saveWorkspace
workspaceJpaRepository.saveAndFlush(Workspace.create(name, description))

// AccountRepositoryIT
val workspace = workspaceJpaRepository.saveAndFlush(Workspace.create("공용 워크스페이스"))
```

- [ ] **Step 5: Querydsl 생성 모델을 확인하고 영속 필드 경로로 조회 구현 조정**

Run: `rtk ./gradlew kspKotlin`

Expected: `build/generated/ksp/main/kotlin/com/heymoa/workspace/domain/QWorkspace.kt`에 `persistedName`, `persistedDescription` 경로가 생성된다.

`WorkspaceQueryDaoImpl`의 projection 필드를 다음과 같이 바꾼다.

```kotlin
QWorkspaceSummaryProjection(
    workspace.id,
    workspace.persistedName,
    workspace.persistedDescription,
    workspaceMember.role,
    isDefault,
)
```

- [ ] **Step 6: 도메인과 JPA/Querydsl 테스트 GREEN 확인**

Run: `rtk ./gradlew test --tests com.heymoa.workspace.domain.WorkspaceTest --tests com.heymoa.workspace.infra.persistence.WorkspaceQueryDaoIT --tests com.heymoa.auth.infra.persistence.AccountRepositoryIT`

Expected: 세 테스트 클래스가 모두 통과한다.

- [ ] **Step 7: Task 1 커밋**

```bash
rtk proxy git add src/main/kotlin/com/heymoa/workspace/domain/Workspace.kt src/main/kotlin/com/heymoa/auth/application/ProvisionGoogleUserHandler.kt src/main/kotlin/com/heymoa/workspace/infra/persistence/WorkspaceQueryDaoImpl.kt src/test/kotlin/com/heymoa/workspace/domain/WorkspaceTest.kt src/test/kotlin/com/heymoa/workspace/infra/persistence/WorkspaceQueryDaoIT.kt src/test/kotlin/com/heymoa/workspace/presentation/api/WorkspaceControllerE2eTest.kt src/test/kotlin/com/heymoa/auth/infra/persistence/AccountRepositoryIT.kt
rtk proxy git commit -m "refactor: Workspace 생성을 정적 팩토리로 캡슐화"
```

### Task 2: 통합 테스트 명명과 프로젝트 규칙 정리

**Files:**
- Rename: `src/test/kotlin/com/heymoa/auth/application/OAuth2LoginIT.kt` → `src/test/kotlin/com/heymoa/auth/application/OAuth2LoginServiceIT.kt`
- Modify: `src/test/kotlin/com/heymoa/auth/application/OAuth2LoginServiceIT.kt`
- Modify: `AGENTS.md`

**Interfaces:**
- Produces: 테스트 대상 클래스명 + `IT` 통합 테스트 명명 규칙
- Produces: 테스트 대상 클래스명 + `E2eTest` E2E 테스트 명명 규칙
- Produces: private 생성자 + 정적 팩토리 + 외부 setter 비노출 엔티티 규칙

- [ ] **Step 1: 서비스 통합 테스트 이름 변경**

파일을 `OAuth2LoginServiceIT.kt`로 옮기고 클래스 선언을 변경한다.

```kotlin
class OAuth2LoginServiceIT(
    private val oauth2LoginService: OAuth2LoginService,
    private val userJpaRepository: UserJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val workspaceMemberJpaRepository: WorkspaceMemberJpaRepository,
    private val accountJpaRepository: AccountJpaRepository,
) : AbstractIntegrationTest() {
```

- [ ] **Step 2: AGENTS.md에 엔티티 생성 규칙 추가**

아키텍처 규칙에 다음 항목을 추가한다.

```markdown
### ⑥ 엔티티 생성 및 상태 캡슐화 규칙 (Entity Construction & Encapsulation Rules)
- 생성 시 불변식 검증이나 정규화가 필요한 엔티티는 주 생성자를 `private`으로 선언하고 의미 있는 정적 팩토리 메서드로 생성합니다.
- JPA 영속 필드는 생성자에 명시하되 외부에 public/protected setter를 노출하지 않습니다.
- 상태 변경은 검증과 정규화를 수행하는 도메인 메서드를 통해서만 처리합니다.
- Hibernate용 기본 생성자를 애플리케이션 생성 API로 사용하지 않습니다.
```

- [ ] **Step 3: AGENTS.md의 테스트 명명 규칙 구체화**

기존 `*IT` 문장을 다음 내용으로 교체한다.

```markdown
- 통합 테스트 클래스와 파일은 **테스트 대상 클래스의 기존 이름에 `IT`**를 붙여 명명합니다. (`OAuth2LoginService` → `OAuth2LoginServiceIT`, `AccountRepository` → `AccountRepositoryIT`)
- E2E 테스트 클래스와 파일은 **테스트 대상 클래스의 기존 이름에 `E2eTest`**를 붙여 명명합니다. (`WorkspaceController` → `WorkspaceControllerE2eTest`)
- `*IntegrationTest` 접미사나 테스트 대상 클래스명을 생략한 축약형은 사용하지 않습니다.
```

- [ ] **Step 4: 이름과 규칙 정적 검증**

Run: `rtk rg -n "class OAuth2LoginIT|class .*IntegrationTest|@DisplayName|protected set|Workspace\\(" src/main src/test AGENTS.md`

Expected: `AbstractIntegrationTest` 선언과 정적 팩토리 내부의 private 생성자 호출을 제외하고 금지 패턴이 없다.

- [ ] **Step 5: 변경된 서비스 통합 테스트 실행**

Run: `rtk ./gradlew test --tests com.heymoa.auth.application.OAuth2LoginServiceIT`

Expected: `OAuth2LoginServiceIT`가 통과한다.

- [ ] **Step 6: Task 2 커밋**

```bash
rtk proxy git add AGENTS.md src/test/kotlin/com/heymoa/auth/application/OAuth2LoginIT.kt src/test/kotlin/com/heymoa/auth/application/OAuth2LoginServiceIT.kt
rtk proxy git commit -m "test: 통합 테스트와 엔티티 생성 규칙 구체화"
```

### Task 3: 전체 회귀 검증

**Files:**
- Verify: 전체 프로덕션 및 테스트 소스

**Interfaces:**
- Consumes: `Workspace.create(...)`, private 영속 필드, 대상 기반 테스트 명명 규칙
- Produces: 포맷·컴파일·단위·통합·E2E 검증 증거

- [ ] **Step 1: 포맷과 전체 테스트 실행**

Run: `rtk ./gradlew spotlessCheck test`

Expected: Gradle exit code 0, 테스트 실패 0건.

- [ ] **Step 2: 클린 빌드 실행**

Run: `rtk ./gradlew clean build`

Expected: `BUILD SUCCESSFUL`, Gradle exit code 0.

- [ ] **Step 3: 금지 패턴과 diff 검증**

Run: `rtk rg -n "class OAuth2LoginIT|class .*IntegrationTest|@DisplayName|protected set" src/main src/test AGENTS.md`

Expected: `AbstractIntegrationTest` 선언 외 금지 패턴이 없다.

Run: `rtk proxy git diff --check && rtk proxy git status --short`

Expected: whitespace 오류가 없고 작업 트리가 깨끗하다.
