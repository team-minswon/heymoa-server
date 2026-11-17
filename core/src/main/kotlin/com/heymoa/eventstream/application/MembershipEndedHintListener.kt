package com.heymoa.eventstream.application

import com.heymoa.shared.application.UserEventHintPort
import com.heymoa.shared.domain.UserEventHint
import com.heymoa.workspace.application.event.WorkspaceMembershipEndedEvent
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener

@Component
class MembershipEndedHintListener(private val hints: UserEventHintPort) {
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun on(event: WorkspaceMembershipEndedEvent) =
        hints.publish(UserEventHint.MembershipChanged(event.userId, event.workspaceId))
}
