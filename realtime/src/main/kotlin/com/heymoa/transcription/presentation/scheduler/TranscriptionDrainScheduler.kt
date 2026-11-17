package com.heymoa.transcription.presentation.scheduler

import com.heymoa.shared.application.event.LoadBalancerDrainingEvent
import com.heymoa.transcription.application.TaskMetadataPort
import com.heymoa.transcription.application.TranscriptionStreamHandler
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.context.event.ContextClosedEvent
import org.springframework.context.event.EventListener
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.time.Instant

/**
 * ECS 제어면에 먼저 묻습니다. 배포에서 ALB 가 해제 지연(60초) 끝에 소켓을 끊고 SIGTERM 은 그 뒤에 옵니다. 제어면 `STOPPED` 뒤
 * ALB 가 대상을 draining 으로 돌리기까지 운영에서 11~32초라, 그 전에 옮기면 새 소켓이 아직 이 태스크로 옵니다.
 */
@Component
class TranscriptionDrainScheduler(
    private val metadata: TaskMetadataPort,
    private val streamHandler: TranscriptionStreamHandler,
    private val clock: Clock,
    private val events: ApplicationEventPublisher,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Volatile
    private var lastFailure: String? = null

    @Volatile
    private var stoppingSince: Instant? = null

    @Volatile
    private var warnedAlb = false

    @Volatile
    private var announcedDraining = false

    @Volatile
    private var drainTriggerLogged = false

    @Scheduled(fixedDelayString = "PT5S")
    fun run() {
        val stopping = runCatching { metadata.isStopping() }
            .onSuccess { lastFailure = null }
            .onFailure { if (it is Error) throw it }
            .onFailure {
                val type = it.javaClass.simpleName
                if (type != lastFailure) log.warn("ECS 태스크 종료 조회 실패: exception={}", type)
                lastFailure = type
            }
            .getOrDefault(false)
        if (!stopping) return
        val exit = leftLoadBalancer() ?: return
        if (exit == AlbExit.CONFIRMED && !announcedDraining) {
            announcedDraining = true
            events.publishEvent(LoadBalancerDrainingEvent)
        }
        logDrainTrigger(exit.trigger, CONTROL_PLANE_NOTICE)
        Thread.ofVirtual().name("transcription-drain").start {
            streamHandler.drainAll(CONTROL_PLANE_NOTICE)
        }
    }

    private fun leftLoadBalancer(): AlbExit? {
        val since = stoppingSince ?: clock.instant().also { stoppingSince = it }
        val out = runCatching { metadata.isOutOfLoadBalancer() }.getOrElse {
            if (it is Error) throw it
            warnAlbOnce("ALB 이탈 조회 실패: exception={}", it.javaClass.simpleName)
            return AlbExit.UNKNOWN
        }
        if (out) return AlbExit.CONFIRMED
        if (Duration.between(since, clock.instant()) < ALB_WAIT) return null
        warnAlbOnce("ALB 이탈 확인 실패: reason=timeout, elapsedMs={}", ALB_WAIT.toMillis())
        return AlbExit.TIMED_OUT
    }

    private enum class AlbExit(val trigger: String) {
        CONFIRMED("control_plane"),
        UNKNOWN("alb_unknown"),
        TIMED_OUT("alb_timeout"),
    }

    private fun logDrainTrigger(trigger: String, notice: Duration) {
        if (drainTriggerLogged) return
        drainTriggerLogged = true
        log.info("전사 드레인 시작: trigger={}, noticeMs={}", trigger, notice.toMillis())
    }

    private fun warnAlbOnce(message: String, vararg args: Any) {
        if (warnedAlb) return
        warnedAlb = true
        log.warn(message, *args)
    }

    @Order(Ordered.LOWEST_PRECEDENCE)
    @EventListener(ContextClosedEvent::class)
    fun onShutdown() {
        logDrainTrigger(SHUTDOWN_TRIGGER, STOP_NOTICE)
        streamHandler.drainAll(STOP_NOTICE)
    }

    private companion object {
        const val SHUTDOWN_TRIGGER = "shutdown"

        val ALB_WAIT: Duration = Duration.ofSeconds(40)

        val CONTROL_PLANE_NOTICE: Duration = Duration.ofSeconds(55)

        val STOP_NOTICE: Duration = Duration.ofSeconds(25)
    }
}
