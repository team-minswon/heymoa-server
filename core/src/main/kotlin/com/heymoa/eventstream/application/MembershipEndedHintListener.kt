package com.heymoa.eventstream.application

import com.heymoa.shared.application.UserEventHintPort
import com.heymoa.shared.domain.UserEventHint
import com.heymoa.workspace.application.event.WorkspaceMembershipEndedEvent
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener

/**
 * 이탈·추방을 커밋 뒤 `membership.changed` 로 낸다 (APP-1343). 이벤트는 워크스페이스 락을 쥔 트랜잭션 안에서 나오고 그 자리의
 * 동기 리스너(위임·연동 회수)는 그대로다 — 힌트만 커밋 뒤로 뺀다. 롤백된 이탈은 내지 않는다. 포트는 큐에 넣기만 한다.
 */
@Component
class MembershipEndedHintListener(private val hints: UserEventHintPort) {
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun on(event: WorkspaceMembershipEndedEvent) =
        hints.publish(UserEventHint.MembershipChanged(event.userId, event.workspaceId))
}
