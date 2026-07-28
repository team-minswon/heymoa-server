package com.heymoa.note.presentation.ws

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties(prefix = "note-topic")
data class NoteTopicProperties(
    val subscriptionRevalidationInterval: Duration,
    val maxSubscribersPerNote: Int,
    val outbound: OutboundProperties,
) {
    init {
        require(!subscriptionRevalidationInterval.isZero && !subscriptionRevalidationInterval.isNegative) {
            "노트 토픽 구독 재검증 주기는 양수여야 합니다."
        }
        require(maxSubscribersPerNote > 0) { "노트별 구독자 상한은 양수여야 합니다." }
    }

    data class OutboundProperties(val corePoolSize: Int, val maxPoolSize: Int, val queueCapacity: Int) {
        init {
            require(corePoolSize > 0) { "STOMP outbound core pool 크기는 양수여야 합니다." }
            require(maxPoolSize >= corePoolSize) { "STOMP outbound max pool은 core pool 이상이어야 합니다." }
            require(queueCapacity >= 0) { "STOMP outbound queue 크기는 음수일 수 없습니다." }
        }
    }
}
