package com.heymoa.shared.infra

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/**
 * 사용자 단위 이벤트 스트림(`GET /v1/events`)과 힌트 발행 (APP-1331). 힌트를 만드는 리스너(core)·Valkey 발행기(infra)·
 * 스트림(api)이 함께 읽어 `shared` 에 둔다.
 *
 * **기본은 꺼짐이다.** 꺼져 있으면 경로가 없어 `404`(web 은 재시도를 멈추고 지금 간격의 폴링을 유지한다), Valkey 구독도
 * 하지 않고, 리스너는 조회도 하지 않으며 발행기는 아무것도 넣지 않는다. 상한·수명·주기 값은 부하 시험 전 제안값이다.
 */
@ConfigurationProperties(prefix = "user-event-stream")
data class UserEventStreamProperties(
    val enabled: Boolean = false,
    /** 주석 행 하트비트. ALB idle(120초)과 계약 한도(20초 이내) 안이어야 한다. */
    val heartbeatInterval: Duration = Duration.ofSeconds(15),
    /** 연결 최대 수명. 실제 수명은 이 값 ± [maxLifetimeJitter] 와 인증 토큰 만료 중 이른 것이다. */
    val maxLifetime: Duration = Duration.ofMinutes(25),
    val maxLifetimeJitter: Duration = Duration.ofMinutes(2),
    /** 허용 워크스페이스를 다시 계산하는 주기. 연결마다 이 값의 2/3~4/3 사이로 흩는다(기본 30~60초). */
    val membershipRecheckInterval: Duration = Duration.ofSeconds(45),
    /** 이 수를 넘는 새 연결은 거절한다. 기존 연결은 밀어내지 않는다. */
    val maxConnectionsPerUser: Int = 10,
    /** 넘으면 `503` + `Retry-After`. */
    val maxConnectionsPerInstance: Int = 1000,
    val retryAfter: Duration = Duration.ofSeconds(30),
    /** 연결마다 합쳐 둘 수 있는 `(종류, 대상)` 수. 넘으면 `resync` 한 건으로 대체한다. */
    val maxPendingHints: Int = 100,
    /** `LoadBalancerDrainingEvent` 를 받으면 연결마다 이 창 안의 난수 시각에 닫는다. */
    val drainWindow: Duration = Duration.ofSeconds(10),
    /** 종료(`ContextClosedEvent`) 때의 창. graceful shutdown(20초) 안에서 끝나야 한다. */
    val shutdownWindow: Duration = Duration.ofSeconds(2),
    /** 발행 큐 크기. 가득 차면 버리고 센다. */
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
