package com.heymoa.shared.application

import com.heymoa.shared.domain.UserEventHint
import com.heymoa.shared.infra.UserEventStreamProperties
import org.springframework.stereotype.Component

/**
 * 원천이 부르는 자리 (APP-1343). 목록·멤버십·알림을 바꾼 서비스가 같은 트랜잭션 안에서 부르면 **커밋 뒤에** 힌트를 낸다.
 * 롤백되면 안 낸다. 트랜잭션 밖이면 바로 낸다([afterCommit]). 포트는 큐에 넣기만 하므로 커밋 콜백이 Valkey 를 기다리지 않는다.
 *
 * 꺼져 있으면(기본) 동기화도 등록하지 않는다. 원천 목록은 `UserEventHintSourceCoverageTest` 가 지킨다.
 */
@Component
class UserEventHints(private val port: UserEventHintPort, private val properties: UserEventStreamProperties) {
    fun publishAfterCommit(hint: UserEventHint) {
        if (!properties.enabled) return
        afterCommit { port.publish(hint) }
    }
}
