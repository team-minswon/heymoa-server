# Rate Limiting Filter Conversion Design Spec

## 1. 개요
API Key 우회 취약점 해결을 위해 Rate Limit의 식별자를 `organizationId`로 변경한 것에 이어, 트래픽 폭주 시 DB(Idempotency 테이블)를 선제적으로 보호하기 위해 Rate Limit 검증을 **Servlet Filter 계층으로 전환**하고 필터 체인 순서를 조정합니다.

## 2. 컴포넌트 아키텍처 및 데이터 흐름

```mermaid
flowchart TD
    Request["HTTP Request /v1/analyses"] --> AuthFilter["1. ApiKeyAuthenticationFilter"]
    AuthFilter -- "인증 성공 (ApiKeyPrincipal 바인딩)" --> RateLimitFilter["2. RateLimitingFilter"]
    RateLimitFilter -- "Caffeine 버킷 초과 (429)" --> Return429["429 Rate Limit Exceeded"]
    RateLimitFilter -- "통과" --> IdemFilter["3. IdempotencyFilter"]
    IdemFilter -- "멱등 Replay (DB 트랜잭션 수반)" --> ReturnReplay["200/202 Replay Response"]
    IdemFilter -- "신규 요청" --> Controller["Controller"]
    Controller --> Service["AnalysisAdmissionPipeline (Quota 검사 & DB 저장)"]
```

## 3. 세부 설계 및 변경 사항

### ① `RateLimitingFilter` 신설
- **경로**: `com.realillust.analysis.presentation.api.RateLimitingFilter.kt`
- **클래스 정의**: `OncePerRequestFilter` 상속
- **작동 규칙**:
  - `/v1/analyses` 경로 관련 요청만 필터링합니다.
  - `SecurityContext`에서 `ApiKeyPrincipal`을 추출합니다.
  - 기존 `CaffeineRateLimitGate.check`를 실행하여 제한을 초과한 경우 `AppErrorType.RATE_LIMIT_EXCEEDED` 응답(JSON)을 즉시 작성해 반환(429)하고 필터 체인을 중단합니다.

### ② `SecurityConfig` 필터 등록 순서 조정
- **경로**: `com.realillust.common.presentation.api.security.SecurityConfig.kt`
- **조정 내용**:
  ```kotlin
  http.addFilterBefore(apiKeyAuthenticationFilter, UsernamePasswordAuthenticationFilter::class.java)
  http.addFilterAfter(rateLimitingFilter, ApiKeyAuthenticationFilter::class.java)
  http.addFilterAfter(idempotencyFilter, RateLimitingFilter::class.java)
  ```
  - 인증 필터 바로 다음에 `RateLimitingFilter`를 배치하고, 그 다음에 `IdempotencyFilter`가 오도록 하여 DB 트랜잭션이 발생하는 멱등성 검사 이전에 Rate Limit 필터가 먼저 트래픽을 통제하게 만듭니다.

### ③ 비즈니스 레이어의 `RateLimit` 의존성 제거
- **경로**: `com.realillust.analysis.application.AnalysisAdmissionPipeline.kt`
- **수정 내용**:
  - `AnalysisAdmissionPipeline` 내부에서 더 이상 `RateLimitGate`를 주입받지 않으며, `check(context)` 검사도 제외합니다. (필터 단계에서 이미 검증 완료됨 보증)
  - Quota 검사 및 예약만 단방향으로 처리하게 변경됩니다 (YAGNI 및 관심사 분리).

---

## 4. 검증 및 테스트 계획
- **단위 테스트**: `CaffeineRateLimitGateTest` 등의 비즈니스 검증은 유지되며, `RateLimitingFilter` 에 대한 Mock MVC 기반의 신규 단위 테스트를 보강합니다.
- **통합 테스트**: 기존 `AnalysisJobConcurrencyTest` 및 `WebhookDeliveryConcurrencyTest` 등이 정상 통과함을 보장합니다.
