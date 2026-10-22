package com.heymoa.shared.application

import com.heymoa.shared.domain.UserEventHint

/**
 * 사용자 단위 이벤트 스트림으로 힌트를 낸다 (APP-1331). 여러 도메인이 부르므로 `shared` 에 둔다.
 *
 * **부르는 스레드를 막지 않는다.** 구현은 유한 큐에 넣기만 하고 별도 스레드가 Valkey 로 보낸다. 큐가 가득 차거나 보내기가
 * 실패하면 세고 버린다 — 힌트는 유실을 허용하고, 본 요청은 그것 때문에 늦어지거나 실패하지 않는다. 커밋 뒤에 부른다.
 */
interface UserEventHintPort {
    fun publish(hint: UserEventHint)
}
