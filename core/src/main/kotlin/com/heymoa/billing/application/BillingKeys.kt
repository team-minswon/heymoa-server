package com.heymoa.billing.application

import java.util.UUID

/** 새 승인 시도의 orderId. 34자 영숫자로 흔한 PG 주문번호 규칙과 우리 열(64자) 안이다. 재시도·복구는 이 값을 다시 만들지 않는다. */
fun newOrderId(): String = "hm" + UUID.randomUUID().toString().replace("-", "")

/** 카드 발급(같은 등록의 재전송은 저장된 값을 그대로 쓴다)과 운영자·보상 환불 행의 멱등키. 승인·취소 요청에는 싣지 않는다. */
fun newIdempotencyKey(): String = UUID.randomUUID().toString()
