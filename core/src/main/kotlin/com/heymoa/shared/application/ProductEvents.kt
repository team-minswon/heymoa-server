package com.heymoa.shared.application

import org.springframework.stereotype.Component

@Component
class ProductEvents(private val port: ProductEventPort, private val testTraffic: TestTraffic) {
    fun record(event: ProductEvent) {
        if (testTraffic.of { event.workspaceId } == Traffic.TEST) return
        afterCommit { port.capture(event) }
    }

    fun recordEvenIfRolledBack(event: ProductEvent) {
        if (testTraffic.of { event.workspaceId } == Traffic.TEST) return
        afterCompletion { port.capture(event) }
    }
}
