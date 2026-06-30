# Session Handover: Idempotency Gate and Webhook Signature Implementation

**Date:** 2026-06-30  
**Current Branch:** `dev` (Local clean state, all feature branches merged and deleted)

---

## 1. Idempotency Gate (Issue #30) - 완료 요약

### 1.1 개요 및 구현 구조
- **목적**: API 파트너사로부터 유입되는 동일 요청(`Idempotency-Key` 헤더 기준)의 중복 처리를 데이터베이스 단에서 완전 방지하고, 진행 중인 요청의 충돌을 보호합니다.
- **스키마**: `V6__create_analysis_idempotency_keys.sql`을 통해 `analysis_idempotency_keys` 테이블 생성 (Unique Key: `idempotency_key`, `organization_id`).
- **키 카노니컬라이징 및 해싱**: `IdempotencyHasher`에서 Jackson 3 properties 순서로 JSON을 정렬하여 SHA-256 해시를 구성.
- **멱등성 게이트 (`PersistentIdempotencyGate`)**: 
  - DB 고유 인덱스 충돌을 잡아서 동시 요청 진입 시 `IdempotencyInProgressException` (HTTP 409) 반환.
  - 동일 바디 재시도 시 이전에 적재된 JSON 결과 페이로드를 읽어 재응답.
  - 다른 바디 재시도 시 `IdempotencyConflictException` (HTTP 409) 반환.

### 1.2 주요 관련 파일
- [V6__create_analysis_idempotency_keys.sql](file:///Users/kms/Desktop/realillust/realillust-server/src/main/resources/db/migration/V6__create_analysis_idempotency_keys.sql)
- [IdempotencyHasher.kt](file:///Users/kms/Desktop/realillust/realillust-server/src/main/kotlin/com/realillust/analysis/application/IdempotencyHasher.kt)
- [PersistentIdempotencyGate.kt](file:///Users/kms/Desktop/realillust/realillust-server/src/main/kotlin/com/realillust/analysis/application/PersistentIdempotencyGate.kt)
- [AnalysisIdempotencyE2eTest.kt](file:///Users/kms/Desktop/realillust/realillust-server/src/test/kotlin/com/realillust/analysis/presentation/AnalysisIdempotencyE2eTest.kt)

---

## 2. Webhook HMAC Signature & Attempt Logging (Issue #31) - 완료 요약

### 2.1 개요 및 구현 구조
- **목적**: 파트너사 웹훅 발송 시 HMAC-SHA256 알고리즘 기반 서명 헤더 및 타임스탬프를 함께 전송해 위조를 방지하고, 발송 시도마다 세부 지연 시간 및 원인 등을 감사 로그로 저장합니다.
- **스키마**: `V7__create_webhook_attempts.sql` 테이블 신설. `webhook_deliveries` 테이블과 ON DELETE CASCADE 관계 형성.
- **웹훅 서명 (`WebhookSigner`)**: `timestamp` + `.` + `rawPayload` 구조를 암호화 키로 HMAC-SHA256 연산 수행 후 `v1=` 접두사를 부착.
- **HTTP 클라이언트 고도화**:
  - `RestTemplate`에서 Spring 6 `RestClient` 기반의 `RestClientWebhookHttpClient`로 마이그레이션 진행.
  - 테스트 슬라이스들과의 컨텍스트 충돌 방지를 위해 `RestClient.builder()` 정적 팩토리를 호출하도록 설계.
- **로깅 및 예외 추적**:
  - `WebhookDeliveryService`에서 `SimpleClientHttpRequestFactory`를 통해 설정된 Connection/Read timeout에 의한 예외(`ResourceAccessException`) 분석.
  - 원인 예외를 정교하게 분기하여 `TIMEOUT`, `CONNECTION_FAILED` 타입으로 매핑 저장.

### 2.2 주요 관련 파일
- [V7__create_webhook_attempts.sql](file:///Users/kms/Desktop/realillust/realillust-server/src/main/resources/db/migration/V7__create_webhook_attempts.sql)
- [WebhookSigner.kt](file:///Users/kms/Desktop/realillust/realillust-server/src/main/kotlin/com/realillust/webhook/application/WebhookSigner.kt)
- [RestClientWebhookHttpClient.kt](file:///Users/kms/Desktop/realillust/realillust-server/src/main/kotlin/com/realillust/webhook/infra/client/RestClientWebhookHttpClient.kt)
- [WebhookDeliveryService.kt](file:///Users/kms/Desktop/realillust/realillust-server/src/main/kotlin/com/realillust/webhook/application/WebhookDeliveryService.kt)
- [WebhookAttemptRepositoryTest.kt](file:///Users/kms/Desktop/realillust/realillust-server/src/test/kotlin/com/realillust/webhook/infra/persistence/WebhookAttemptRepositoryTest.kt)
- [WebhookDeliveryServiceTest.kt](file:///Users/kms/Desktop/realillust/realillust-server/src/test/kotlin/com/realillust/webhook/application/WebhookDeliveryServiceTest.kt)

---

## 3. 다음 세션 참고용 프로젝트 상태 정보 (Next Step Context)
- **현재 브랜치**: `dev` (로컬 컴파일 및 132개 모든 테스트 통과 성공 확인 완료)
- **다음 우선순위**: 
  - `docs/architecture/main/구조도v1.md`, `구조도v2.md`의 Phase 1 단계에 도달하기 위한 남은 설계 분석.
  - `Analysis 요청/worker contract` 확정 작업 또는 이미지 분석 Worker 연동 흐름 보강 진행.
