package com.heymoa.outbox.application.exception

/** 브로커 전송이 시한을 넘겼습니다. 보내지지 않았다는 뜻이 아니라 브로커가 받고 응답만 늦었을 수 있어, 다음 재시도가 중복 발행이 될 수 있습니다. */
class OutboxSendTimeoutException(message: String, cause: Throwable) : RuntimeException(message, cause)
