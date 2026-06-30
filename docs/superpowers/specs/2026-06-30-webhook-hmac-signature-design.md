# Webhook HMAC Signature and Attempt Logging Design

작성일: 2026-06-30

## Purpose

이 문서에서는 파트너사 웹훅 엔드포인트 전송의 안전성을 극대화하기 위한 HMAC-SHA256 헤더 서명 및 재전송 공격 방지(Replay Attack)용 타임스탬프 설계를 정의하고, 각 전송 시도 기록을 영구 저장하는 `webhook_attempts` 테이블 구축 설계를 상세히 기술한다.

## Issue And Branch

- Issue: #31
- Branch: `feat/31/webhook-hmac-signature`
- Base: `dev`
- Target PR branch: `dev`

---

## 1. Webhook Signature Design

웹훅 전송 시, 데이터 무결성 검증과 안전성 확보를 위해 HMAC-SHA256을 활용해 서명을 생성한다.

### 1.1 Webhook Headers
웹훅 HTTP POST 요청 시 다음 헤더들이 포함되어야 한다.
- `X-RealIllust-Event-Id`: 발생한 웹훅의 이벤트 식별자 (예: `whd_` 접두사 또는 UUID 포맷)
- `X-RealIllust-Delivery-Id`: 해당 웹훅 발송 작업의 고유 식별자 (`webhook_deliveries.public_id`)
- `X-RealIllust-Timestamp`: 10자리 Epoch Second 정수값 (UTC 기준)
- `X-RealIllust-Signature`: 계산된 서명 문자열 (접두사 `v1=` 포함)
  - 형식: `v1=64자리_소문자_HEX_해시`

### 1.2 Signature Algorithm & Payload
- **서명 대상 Payload**: `timestamp` + `.` + `rawPayload`
  - 예: `1782530000.{"eventType":"analysis.succeeded","analysisId":"..."}`
- **비밀키**: `webhook_endpoints.secret` (평문 문자열)
  - 만약 엔드포인트에 `secret`이 지정되어 있지 않은 경우, 서명 헤더 `X-RealIllust-Signature`와 `X-RealIllust-Timestamp` 생성을 생략한다.
- **서명 알고리즘**: HmacSHA256

---

## 2. Database Schema Design

웹훅 발송 시도의 감사 이력을 저장하기 위해 `webhook_attempts` 테이블을 추가한다.

### 2.1 Flyway Migration
파일명: `V7__create_webhook_attempts.sql`

```sql
CREATE TABLE webhook_attempts (
    id BIGSERIAL PRIMARY KEY,
    webhook_delivery_id BIGINT NOT NULL,
    attempt_number INTEGER NOT NULL,
    response_status INTEGER,
    error_type VARCHAR(64),
    response_body_excerpt VARCHAR(1024),
    latency_ms INTEGER NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT fk_webhook_attempts_delivery
        FOREIGN KEY (webhook_delivery_id)
        REFERENCES webhook_deliveries(id)
        ON DELETE CASCADE
);

CREATE INDEX idx_webhook_attempts_delivery
    ON webhook_attempts (webhook_delivery_id);
```

---

## 3. Class & Component Design

### 3.1 WebhookSigner (NEW)
HMAC-SHA256 해시 연산을 은닉하는 전용 컴포넌트를 설계한다.

```kotlin
package com.realillust.webhook.application

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

object WebhookSigner {
    fun sign(secret: String, timestamp: Long, payload: String): String {
        val message = "$timestamp.$payload"
        val signingKey = SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256")
        val mac = Mac.getInstance("HmacSHA256").apply {
            init(signingKey)
        }
        val rawHmac = mac.doFinal(message.toByteArray(Charsets.UTF_8))
        return "v1=" + rawHmac.joinToString("") { "%02x".format(it) }
    }
}
```

### 3.2 WebhookHttpClient (MODIFY)
타임스탬프와 서명 정보, 식별자를 헤더로 안전하게 주입할 수 있도록 인터페이스 및 구현체를 확장한다.

```kotlin
// Interface
interface WebhookHttpClient {
    fun post(
        url: String,
        headers: Map<String, String>,
        payload: String
    ): WebhookHttpResponse
}
```

구현체는 Spring 6의 `RestClient`를 활용해 타임아웃 및 요청을 관리하도록 `RestClientWebhookHttpClient`로 전환한다.

### 3.3 WebhookDeliveryService (MODIFY)
- 발송 시점에 `X-RealIllust-*` 헤더 맵을 동적으로 구성한다.
- HTTP 호출 후 결과 및 Latency 측정값을 기반으로 `WebhookAttempt` 엔티티를 생성하고, `WebhookDelivery`의 상태 업데이트 트랜잭션과 함께 저장한다.

---

## 4. Verification Plan

### 4.1 Automated Tests
- **WebhookSignerTest (NEW)**: HMAC-SHA256 서명 생성 테스트
- **WebhookDeliveryServiceTest (MODIFY)**:
  - 웹훅 성공 시 `webhook_attempts`에 정상 기록 여부 및 Latency, 200 코드 검증
  - 웹훅 실패(예: 404, 500) 시 `webhook_attempts`에 상태 코드 및 에러 바디 발췌록 기록 검증
  - 네트워크 타임아웃/연결 실패 시 `error_type`이 "TIMEOUT" 또는 "CONNECTION_FAILED"로 기록되는지 검증
- **WebhookE2eTest (NEW/MODIFY)**:
  - 실제 Mock 서버로 전달된 HTTP 요청 헤더에 `X-RealIllust-Signature`와 `X-RealIllust-Timestamp` 등이 올바르게 수신되는지 E2E 검증

### 4.2 Manual Verification
- DB에 직접 적재된 `webhook_attempts` 행을 조회하여 데이터 정합성 확인
