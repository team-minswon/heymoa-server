package com.heymoa.shared.application

import com.heymoa.shared.domain.UserEventHint

/** 부르는 스레드를 막지 않습니다. 큐가 차거나 보내기가 실패하면 버립니다(유실 허용). 커밋 뒤에 부릅니다. */
interface UserEventHintPort {
    fun publish(hint: UserEventHint)
}
