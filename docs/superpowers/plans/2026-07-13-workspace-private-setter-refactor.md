# Workspace Private Setter Refactor Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** `Workspace`의 별도 `persistedName`/`persistedDescription` 필드와 위임 getter를 제거하고, 도메인 프로퍼티에 `private set`을 적용한다.

**Architecture:** private 주 생성자는 입력값을 일반 매개변수로 받고, 클래스 본문의 `name`, `description` JPA 프로퍼티 초기화가 정규화를 강제한다. 외부 변경은 private setter로 차단하고 생성·변경은 `create(...)`, `createDefault(...)`, `update(...)`를 통과한다. Querydsl은 도메인 프로퍼티와 동일한 `workspace.name`, `workspace.description` 경로를 사용한다.

**Tech Stack:** Kotlin, Spring Boot, Hibernate/JPA, Querydsl KSP, Kotest, Gradle

## Global Constraints

- `Workspace`의 주 생성자는 `private`이다.
- 이름과 설명은 클래스 본문의 JPA 영속 프로퍼티로 보관한다.
- `name`, `description`은 JPA all-open 변환을 막는 `final var`이며 setter는 `private`이다.
- 일반 Workspace 생성은 `Workspace.create(name: String, description: String? = null)`로 수행한다.
- 최초 가입용 기본 Workspace는 `Workspace.createDefault(userName: String)`로 생성한다.
- 상태 변경은 `Workspace.update(name: String, description: String?)`로만 수행한다.
- API와 데이터베이스 스키마는 변경하지 않는다.
- Querydsl 경로는 `workspace.name`, `workspace.description`을 사용한다.

---

## File Structure

- `src/test/kotlin/com/heymoa/workspace/domain/WorkspaceTest.kt`: 이름과 설명의 setter가 private인지 검증한다.
- `src/main/kotlin/com/heymoa/workspace/domain/Workspace.kt`: 본문 JPA 프로퍼티와 private setter로 상태를 보관한다.
- `src/main/kotlin/com/heymoa/workspace/infra/persistence/WorkspaceQueryDaoImpl.kt`: 도메인 이름과 동일한 Querydsl 경로를 사용한다.
- `src/main/kotlin/com/heymoa/auth/application/ProvisionGoogleUserHandler.kt`: 기본 Workspace 팩토리를 사용한다.
- `AGENTS.md`: 생성자 필드 강제 문구를 제거하고 private setter 기반 캡슐화 규칙을 기록한다.

### Task 1: Workspace 영속 프로퍼티 단순화

**Files:**
- Modify: `src/test/kotlin/com/heymoa/workspace/domain/WorkspaceTest.kt`
- Modify: `src/main/kotlin/com/heymoa/workspace/domain/Workspace.kt`
- Modify: `src/main/kotlin/com/heymoa/workspace/infra/persistence/WorkspaceQueryDaoImpl.kt`
- Modify: `src/main/kotlin/com/heymoa/auth/application/ProvisionGoogleUserHandler.kt`

**Interfaces:**
- Preserves: `Workspace.create(name: String, description: String? = null): Workspace`
- Produces: `Workspace.createDefault(userName: String): Workspace`
- Preserves: `Workspace.update(name: String, description: String?)`
- Produces: `Workspace.name: String` with private setter
- Produces: `Workspace.description: String?` with private setter

- [ ] **Step 1: private setter를 요구하는 실패 테스트 작성**

`WorkspaceTest.kt`에 리플렉션 import와 다음 테스트를 추가한다.

```kotlin
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.reflect.KMutableProperty1
import kotlin.reflect.KVisibility
import kotlin.reflect.full.memberProperties

it("이름과 설명은 외부에서 직접 변경할 수 없다") {
    val nameProperty = Workspace::class.memberProperties
        .single { it.name == "name" }
        .shouldBeInstanceOf<KMutableProperty1<*, *>>()
    val descriptionProperty = Workspace::class.memberProperties
        .single { it.name == "description" }
        .shouldBeInstanceOf<KMutableProperty1<*, *>>()

    nameProperty.setter.visibility shouldBe KVisibility.PRIVATE
    descriptionProperty.setter.visibility shouldBe KVisibility.PRIVATE
}

it("긴 Google 표시 이름으로도 100자 이하 기본 워크스페이스를 만든다") {
    val workspace = Workspace.createDefault("가".repeat(150))

    workspace.name.length shouldBe 100
    workspace.name.endsWith("'s 워크스페이스") shouldBe true
    workspace.description.shouldBeNull()
}
```

- [ ] **Step 2: 테스트를 실행해 RED 확인**

Run: `rtk ./gradlew test --tests com.heymoa.workspace.domain.WorkspaceTest`

Expected: 기존 위임 getter가 `KMutableProperty1`이 아니거나 `createDefault`가 없어 테스트가 실패한다.

- [ ] **Step 3: 본문 JPA 프로퍼티와 private setter 구현**

`Workspace.kt`의 엔티티 선언과 상태 변경을 다음 구조로 바꾼다.

```kotlin
@Entity
@Table(name = "workspaces")
class Workspace private constructor(
    name: String,
    description: String?,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(length = MAX_NAME_LENGTH, nullable = false)
    final var name: String = normalizeName(name)
        private set

    @Column(length = MAX_DESCRIPTION_LENGTH)
    final var description: String? = normalizeDescription(description)
        private set

    fun update(name: String, description: String?) {
        this.name = normalizeName(name)
        this.description = normalizeDescription(description)
    }

    companion object {
        const val MAX_NAME_LENGTH = 100
        const val MAX_DESCRIPTION_LENGTH = 1_000
        private const val DEFAULT_NAME_SUFFIX = "'s 워크스페이스"

        fun create(name: String, description: String? = null): Workspace = Workspace(
            name = name,
            description = description,
        )

        fun createDefault(userName: String): Workspace = Workspace(
            name = defaultName(userName),
            description = null,
        )

        private fun defaultName(userName: String): String =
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

`ProvisionGoogleUserHandler`의 기본 Workspace 생성을 다음과 같이 바꾼다.

```kotlin
val workspace = workspaceRepository.save(Workspace.createDefault(command.name))
```

- [ ] **Step 4: Querydsl 모델 재생성 및 경로 확인**

Run: `rtk ./gradlew kspKotlin`

Expected: `QWorkspace.kt`에 `name`, `description` 경로가 생성되고 `persistedName`, `persistedDescription`은 사라진다.

- [ ] **Step 5: Querydsl projection 경로 단순화**

`WorkspaceQueryDaoImpl`의 projection을 다음과 같이 변경한다.

```kotlin
QWorkspaceSummaryProjection(
    workspace.id,
    workspace.name,
    workspace.description,
    workspaceMember.role,
    isDefault,
)
```

- [ ] **Step 6: 도메인과 Querydsl 테스트 GREEN 확인**

Run: `rtk ./gradlew test --tests com.heymoa.workspace.domain.WorkspaceTest --tests com.heymoa.auth.application.ProvisionGoogleUserHandlerTest --tests com.heymoa.workspace.infra.persistence.WorkspaceQueryDaoIT`

Expected: 세 테스트 클래스가 모두 통과한다.

### Task 2: 프로젝트 엔티티 규칙 갱신

**Files:**
- Modify: `AGENTS.md`

**Interfaces:**
- Produces: private 생성자·정적 팩토리·private setter 기반 엔티티 캡슐화 규칙

- [ ] **Step 1: AGENTS.md 규칙 수정**

엔티티 생성 및 상태 캡슐화 규칙을 다음 내용으로 교체한다.

```markdown
### ⑥ 엔티티 생성 및 상태 캡슐화 규칙 (Entity Construction & Encapsulation Rules)
- 생성 시 불변식 검증이나 정규화가 필요한 엔티티는 주 생성자를 `private`으로 선언하고 의미 있는 정적 팩토리 메서드로 생성합니다.
- JPA 영속 프로퍼티는 도메인 의미가 드러나는 이름을 사용하고, 외부에 public/protected setter를 노출하지 않습니다. 변경이 필요하면 `private set`으로 제한합니다.
- `allOpen`이 `@Entity` 프로퍼티를 open으로 변환하므로 `private set`을 사용하는 JPA 프로퍼티는 **`final var`** 로 선언합니다.
- private 생성자 내부의 영속 프로퍼티 초기화 시점에 검증과 정규화를 적용해 모든 정적 팩토리 경로가 불변식을 지키도록 합니다.
- 상태 변경은 검증과 정규화를 수행하는 도메인 메서드를 통해서만 처리합니다.
- Hibernate용 기본 생성자를 애플리케이션 생성 API로 사용하지 않습니다.
```

- [ ] **Step 2: 금지 패턴 확인**

Run: `rtk rg -n "persistedName|persistedDescription|protected set" src/main/kotlin/com/heymoa/workspace AGENTS.md`

Expected: `persistedName`, `persistedDescription`, Workspace의 `protected set`이 없다. AGENTS.md의 금지 규칙 설명에 포함된 `protected setter` 문자열만 허용한다.

### Task 3: 전체 검증과 커밋

**Files:**
- Verify: 전체 프로덕션 및 테스트 소스

**Interfaces:**
- Consumes: private setter Workspace와 도메인 이름 기반 Querydsl 경로
- Produces: 포맷·컴파일·단위·통합·E2E 검증 증거

- [ ] **Step 1: 전체 검증**

Run: `rtk ./gradlew spotlessCheck test`

Expected: Gradle exit code 0, 테스트 실패 0건.

Run: `rtk ./gradlew clean build`

Expected: `BUILD SUCCESSFUL`, Gradle exit code 0.

- [ ] **Step 2: diff와 작업 트리 확인**

Run: `rtk proxy git diff --check && rtk proxy git status --short`

Expected: whitespace 오류가 없으며 커밋 전 변경 파일은 `Workspace.kt`, `WorkspaceTest.kt`, `WorkspaceQueryDaoImpl.kt`, `ProvisionGoogleUserHandler.kt`, `AGENTS.md`, 설계 및 계획 문서뿐이다.

- [ ] **Step 3: 구현 커밋**

```bash
rtk proxy git add AGENTS.md src/main/kotlin/com/heymoa/workspace/domain/Workspace.kt src/main/kotlin/com/heymoa/workspace/infra/persistence/WorkspaceQueryDaoImpl.kt src/main/kotlin/com/heymoa/auth/application/ProvisionGoogleUserHandler.kt src/test/kotlin/com/heymoa/workspace/domain/WorkspaceTest.kt docs/superpowers/specs/2026-07-13-workspace-entity-encapsulation-design.md docs/superpowers/plans/2026-07-13-workspace-private-setter-refactor.md
rtk proxy git commit -m "refactor: Workspace 영속 프로퍼티 단순화"
```
