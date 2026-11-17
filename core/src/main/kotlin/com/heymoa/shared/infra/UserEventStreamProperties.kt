package com.heymoa.shared.infra

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties(prefix = "user-event-stream")
data class UserEventStreamProperties(
    val enabled: Boolean = false,
    /** 주석 행 하트비트입니다. ALB idle(120초) 안이어야 합니다. */
    val heartbeatInterval: Duration = Duration.ofSeconds(15),
    val maxLifetime: Duration = Duration.ofMinutes(25),
    val maxLifetimeJitter: Duration = Duration.ofMinutes(2),
    val membershipRecheckInterval: Duration = Duration.ofSeconds(45),
    val maxConnectionsPerUser: Int = 10,
    val maxConnectionsPerInstance: Int = 1000,
    val retryAfter: Duration = Duration.ofSeconds(30),
    val maxPendingHints: Int = 100,
    val drainWindow: Duration = Duration.ofSeconds(10),
    val shutdownWindow: Duration = Duration.ofSeconds(2),
    val publishQueueCapacity: Int = 1000,
) {
    init {
        listOf(heartbeatInterval, maxLifetime, membershipRecheckInterval, retryAfter).forEach {
            require(!it.isZero && !it.isNegative) { "이벤트 스트림 시간 설정은 양수여야 합니다." }
        }
        require(!maxLifetimeJitter.isNegative && maxLifetimeJitter < maxLifetime) {
            "최대 수명 지터는 0 이상이고 최대 수명보다 짧아야 합니다."
        }
        require(!drainWindow.isNegative && !shutdownWindow.isNegative) { "드레인 창은 음수일 수 없습니다." }
        require(maxConnectionsPerUser > 0 && maxConnectionsPerInstance > 0) { "연결 상한은 양수여야 합니다." }
        require(maxPendingHints > 0 && publishQueueCapacity > 0) { "힌트 큐 크기는 양수여야 합니다." }
    }
}
