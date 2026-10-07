package com.heymoa.outbox.application.exception

/**
 * 브로커 전송이 시한을 넘겼다. 핸들러가 브로커 SDK 를 모른 채 시한 초과를 따로 세게 하려고 둔다.
 *
 * **보내지지 않았다는 뜻이 아니다.** 브로커가 받고 응답만 늦었을 수 있어, 다음 주기 재시도가 중복 발행이 될 수 있다.
 *
 * `BaseException` 이 아닌 것은 REST 로 나가는 업무 예외가 아니라서다 -- 발행 스레드에서만 난다.
 */
class OutboxSendTimeoutException(message: String, cause: Throwable) : RuntimeException(message, cause)
