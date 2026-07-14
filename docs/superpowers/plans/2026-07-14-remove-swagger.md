# Swagger 제거 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Heymoa Server의 Swagger/springdoc 실행 코드와 개발 규칙을 제거하되 기존 REST API와 인증 동작을 유지한다.

**Architecture:** presentation 계층에 붙은 Swagger 메타데이터를 먼저 제거하고, 이어서 springdoc 의존성·구성·설정·Security 예외를 삭제한다. API DTO와 Controller의 Kotlin 타입 및 Spring MVC 어노테이션은 변경하지 않으며, 과거 `docs/superpowers/**` 기록은 보존한다.

**Tech Stack:** Kotlin 2.3.21, Java 21, Spring Boot 3.5.16, Spring MVC, Spring Security, Gradle, Spotless

## Global Constraints

- 일반 REST API의 요청·응답 형식, `AppResponse` 래핑, 인증·인가 동작은 변경하지 않는다.
- Controller 매핑, 파라미터, 상태 코드와 반환 타입을 유지한다.
- OAuth2 로그인, 토큰 갱신·로그아웃, cookie bearer 인증을 유지한다.
- 과거 `docs/superpowers/**` 설계·계획 문서는 수정하지 않는다.
- 모든 셸 명령은 프로젝트 규칙에 따라 `rtk` 접두사를 사용한다.

---

### Task 1: Presentation 계층의 Swagger 메타데이터 제거

**Files:**
- Modify: `src/main/kotlin/com/heymoa/auth/presentation/api/AuthController.kt`
- Modify: `src/main/kotlin/com/heymoa/user/presentation/api/UserController.kt`
- Modify: `src/main/kotlin/com/heymoa/note/presentation/api/NoteController.kt`
- Modify: `src/main/kotlin/com/heymoa/project/presentation/api/ProjectController.kt`
- Modify: `src/main/kotlin/com/heymoa/workspace/presentation/api/WorkspaceController.kt`
- Modify: `src/main/kotlin/com/heymoa/transcription/presentation/api/TranscriptionSessionController.kt`
- Modify: `src/main/kotlin/com/heymoa/transcription/presentation/api/TranscriptController.kt`
- Modify: all Kotlin files below `src/main/kotlin/com/heymoa/**/presentation/api/dto/`
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/response/AppResponse.kt`
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/response/AppErrorBody.kt`
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/response/AppErrorDetail.kt`

**Interfaces:**
- Consumes: existing Spring MVC Controller methods and presentation DTOs
- Produces: identical Kotlin and JSON API contracts without `io.swagger.v3.oas.annotations.*`

- [ ] **Step 1: Capture the active Swagger annotation baseline**

Run:

```bash
rtk rg -n 'io\.swagger|OpenApiConfig|@(Operation|Parameter|ApiResponses?|SecurityRequirement|Tag|Schema)' src/main/kotlin
```

Expected: matches exist only in presentation API code and `OpenApiConfig.kt`.

- [ ] **Step 2: Remove Controller Swagger declarations**

In the seven Controller files, delete imports from `io.swagger.v3.oas.annotations.*`, the `OpenApiConfig` import, and all declarations using these annotation shapes:

```kotlin
@Tag(...)
@Operation(...)
@Parameter(...)
@SecurityRequirement(...)
@ApiResponse(...)
@ApiResponses(...)
```

For multiline `@ApiResponses(...)`, remove the complete annotation block while preserving the following Spring MVC method annotation and method declaration.

- [ ] **Step 3: Remove DTO and common response schema declarations**

Delete every `io.swagger.v3.oas.annotations.media.Schema` import and every class/property annotation of these forms while preserving the data class fields exactly:

```kotlin
@Schema(...)
@field:Schema(...)
```

- [ ] **Step 4: Verify only the global configuration still references Swagger**

Run:

```bash
rtk rg -n 'io\.swagger|OpenApiConfig|@(Operation|Parameter|ApiResponses?|SecurityRequirement|Tag|Schema)' src/main/kotlin --glob '!**/openapi/OpenApiConfig.kt'
```

Expected: no output and exit code 1.

- [ ] **Step 5: Run formatting and compilation**

Run:

```bash
rtk ./gradlew spotlessApply compileKotlin
```

Expected: `BUILD SUCCESSFUL`.

### Task 2: springdoc 런타임 구성과 개발 규칙 제거

**Files:**
- Delete: `src/main/kotlin/com/heymoa/common/presentation/api/openapi/OpenApiConfig.kt`
- Modify: `build.gradle.kts`
- Modify: `src/main/resources/application-local.yml`
- Modify: `src/main/resources/application-prod.yml`
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/security/SecurityConfig.kt`
- Modify: `AGENTS.md`
- Delete: any Swagger/OpenAPI-only test found below `src/test/`

**Interfaces:**
- Consumes: annotation-free presentation code from Task 1
- Produces: application classpath and runtime routes without springdoc or Swagger UI

- [ ] **Step 1: Remove the Gradle dependency**

Delete the version declaration and dependency block entries:

```kotlin
val springdocVersion = "2.8.17"
// openapi
implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:$springdocVersion")
```

- [ ] **Step 2: Delete OpenAPI configuration and YAML settings**

Delete `OpenApiConfig.kt`. Remove the complete top-level `springdoc:` block from `application-local.yml` and `application-prod.yml`; do not modify neighboring application settings.

- [ ] **Step 3: Remove obsolete Security permit rules**

Delete only these three rules from `SecurityConfig.kt`:

```kotlin
authorize("/swagger-ui.html", permitAll)
authorize("/swagger-ui/**", permitAll)
authorize("/v3/api-docs/**", permitAll)
```

- [ ] **Step 4: Update API contract rules in AGENTS.md**

Rename section `④ API 계약 및 OpenAPI 문서화 규칙 (API Contract & OpenAPI Rules)` to `④ API 계약 규칙 (API Contract Rules)`. Preserve the rules that request/response DTOs belong to presentation, external DTOs end in `Response`, application/domain models are not exposed, and Controllers map application results. Delete all rules prescribing springdoc, Swagger annotations, `OpenApiConfig`, manual OpenAPI YAML, or local Swagger endpoints.

- [ ] **Step 5: Confirm no dedicated OpenAPI test exists**

Run:

```bash
rtk rg -l -i 'swagger|springdoc|openapi|/v3/api-docs|/swagger-ui' src/test
```

Expected: no relevant test file. If a file exists solely for these endpoints, delete that file; do not delete a test where “schema” refers to a database schema.

- [ ] **Step 6: Verify active Swagger references are gone**

Run:

```bash
rtk rg -n -i 'io\.swagger|org\.springdoc|springdoc|swagger-ui|v3/api-docs|OpenApiConfig' build.gradle.kts AGENTS.md src/main src/test
```

Expected: no output and exit code 1.

- [ ] **Step 7: Run formatting and compilation**

Run:

```bash
rtk ./gradlew spotlessApply spotlessCheck compileKotlin compileTestKotlin
```

Expected: `BUILD SUCCESSFUL`.

### Task 3: 전체 회귀 검증

**Files:**
- Verify only: all changed production and test files

**Interfaces:**
- Consumes: Swagger-free application from Tasks 1 and 2
- Produces: verified existing REST API and Security behavior

- [ ] **Step 1: Run the complete automated test suite**

Run:

```bash
rtk ./gradlew test
```

Expected: `BUILD SUCCESSFUL` with all tests passing.

- [ ] **Step 2: Review the final diff**

Run:

```bash
rtk git diff --check
rtk git diff --stat
rtk git status --short
```

Expected: no whitespace errors; changes are limited to Swagger removal, `AGENTS.md`, and the approved design/plan documents.

- [ ] **Step 3: Commit the implementation if requested**

Do not create an implementation commit unless the user explicitly requests it. If requested, stage only the reviewed files and use:

```bash
rtk git commit -m "refactor: Swagger 문서화 제거"
```

