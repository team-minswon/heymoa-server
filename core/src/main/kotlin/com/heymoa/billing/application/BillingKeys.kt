package com.heymoa.billing.application

import java.util.UUID

/** 새 승인 시도의 orderId. 34자 영숫자로 흔한 PG 주문번호 규칙과 우리 열(64자) 안이다. 재시도·복구는 이 값을 다시 만들지 않는다. */
fun newOrderId(): String = "hm" + UUID.randomUUID().toString().replace("-", "")

/** 운영자·보상 환불 행의 멱등키. 승인·취소 요청에는 싣지 않는다. */
fun newIdempotencyKey(): String = UUID.randomUUID().toString()

private val PROVIDER_CODE = Regex("[A-Z0-9_]{1,64}")

/** PG 오류 코드는 정해진 모양만 남기고 나머지는 하나로 접는다. 원문 메시지는 저장·렌더링하지 않는다. */
fun sanitizeProviderCode(code: String?): String = code?.takeIf { PROVIDER_CODE.matches(it) } ?: "PROVIDER_ERROR"
