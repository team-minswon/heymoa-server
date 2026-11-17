package com.heymoa.shared.application

import com.heymoa.shared.domain.UserEventHint
import com.heymoa.shared.infra.UserEventStreamProperties
import org.springframework.stereotype.Component

@Component
class UserEventHints(private val port: UserEventHintPort, private val properties: UserEventStreamProperties) {
    fun publishAfterCommit(hint: UserEventHint) {
        if (!properties.enabled) return
        afterCommit { port.publish(hint) }
    }
}
