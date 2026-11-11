package com.heymoa.billing.application

import java.util.UUID

/** 새 승인 시도의 orderId. 토스 규칙(6~64자, 영숫자·`-`·`_`)과 우리 열(64자) 안이다. 재시도·복구는 이 값을 다시 만들지 않는다. */
fun newOrderId(): String = "hm" + UUID.randomUUID().toString().replace("-", "")

/** 새 승인 시도의 멱등키. 같은 시도의 재전송은 저장된 값을 그대로 쓴다. */
fun newIdempotencyKey(): String = UUID.randomUUID().toString()
