# Rate Limiting Filter Conversion Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Rate Limit 처리를 컨트롤러 진입 전인 Servlet Filter 단(`RateLimitingFilter`)으로 전환하여, 트래픽 폭주 시 DB 조회를 수반하는 멱등성 필터 이전에 차단하고 비즈니스 파이프라인(`AnalysisAdmissionPipeline`)을 정돈합니다.

**Architecture:**
- `ApiKeyAuthenticationFilter` 바로 뒤에 `RateLimitingFilter`를 배치하여 `SecurityContext`의 `ApiKeyPrincipal`을 이용해 속도 제한을 검증합니다.
- `AnalysisAdmissionPipeline` 에서 `RateLimitGate` 의존성을 제거하고 Quota 예약 로직만 남깁니다.

**Tech Stack:** Kotlin, Spring Boot, Spring Security, Caffeine Cache, Kotest, MockK

## Global Constraints
- 모든 테스트 명 및 설명은 한글로 작성합니다.
- 변경 후 `./gradlew spotlessApply` 및 `./gradlew test`를 실행하여 정합성을 상시 유지합니다.

---

### Task 1: `RateLimitingFilter` 신설 및 단위 테스트 (TDD)

**Files:**
- Create: `src/main/kotlin/com/realillust/analysis/presentation/api/RateLimitingFilter.kt`
- Create: `src/test/kotlin/com/realillust/analysis/presentation/api/RateLimitingFilterTest.kt`

**Interfaces:**
- Consumes: `CaffeineRateLimitGate`
- Produces: `RateLimitingFilter`

- [x] **Step 1: 실패하는 단위 테스트 작성**
- [x] **Step 2: 컴파일 에러 상태 확인**
- [x] **Step 3: `RateLimitingFilter` 구현**
- [x] **Step 4: 테스트 실행 및 검증**
- [x] **Step 5: Commit**

---

### Task 2: `SecurityConfig` 필터 등록 순서 조정 및 비즈니스 파이프라인 정돈

**Files:**
- Modify: `src/main/kotlin/com/realillust/common/presentation/api/security/SecurityConfig.kt`
- Modify: `src/main/kotlin/com/realillust/analysis/application/AnalysisAdmissionPipeline.kt`

**Steps:**
- [x] **Step 1: `SecurityConfig.kt` 에 `RateLimitingFilter` 연동**
- [x] **Step 2: `AnalysisAdmissionPipeline` 에서 `RateLimitGate` 검사 제거**
- [x] **Step 3: `AnalysisAdmissionPipelineTest.kt` 단위 테스트 수정 (해당사항 없음 확인)**
- [x] **Step 4: spotless 및 전체 테스트 수행**
- [x] **Step 5: Commit**
