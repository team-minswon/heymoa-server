package com.heymoa.transcription.presentation.scheduler

import com.heymoa.shared.application.event.LoadBalancerDrainingEvent
import com.heymoa.transcription.application.TranscriptionStreamHandler
import com.heymoa.transcription.infra.ecs.EcsTaskMetadataClient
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
 * 이 태스크가 내려간다는 것을 알면 전사 부착을 다른 태스크로 옮긴다.
 *
 * 먼저 ECS 제어면에 묻는다. 배포에서 ALB 가 해제 지연(60초) 끝에 소켓을 끊고 SIGTERM 은 그 뒤에 와서,
 * SIGTERM 에 기대면 브라우저가 소켓이 끊긴 뒤에야 안다. ECS 밖이거나 그걸 놓쳤으면 컨텍스트 종료가 받는다 —
 * 웹소켓 브로커가 멈추기 전에 발행되는 이벤트다.
 *
 * 제어면이 멈추기로 해도 ALB 가 나를 뺄 때까지 기다린다. 제어면 `STOPPED` 뒤 ALB 가 대상을 draining 으로
 * 돌리기까지 운영에서 11~32초였고, 그 전에 옮기면 새 소켓이 아직 이 태스크로 와서 튕긴다. draining 부터 해제 지연 60초 뒤에
 * ALB 가 끊고 그 뒤 SIGTERM·stopTimeout 60초라, draining 을 보고 옮겨도 55초가 남는다. draining 을 [ALB_WAIT] 안에 못 보거나
 * 못 물으면 기다리지 않고 옮긴다 — 32초보다 늦게 빠졌다면 옮긴 뒤 한 번 더 튕길 뿐이고, 못 옮기면 녹음이 잘린다.
 */
@Component
class TranscriptionDrainScheduler(
    private val metadata: EcsTaskMetadataClient,
    private val streamHandler: TranscriptionStreamHandler,
    private val clock: Clock,
    private val events: ApplicationEventPublisher,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 5초 주기라 실패가 이어지면 하루 17,280줄이다. 유형이 바뀔 때만 적는다 — 권한이 빠지면 첫 줄로 안다. */
    @Volatile
    private var lastFailure: String? = null

    /** 제어면이 멈추기로 한 것을 처음 본 때. `STOPPED` 는 되돌아가지 않는다. */
    @Volatile
    private var stoppingSince: Instant? = null

    @Volatile
    private var warnedAlb = false

    @Volatile
    private var announcedDraining = false

    /** 드레인이 어느 길로 시작됐는지 한 번만 남긴다. 제어면 길이 한 번이라도 열렸으면 종료 신호는 폴백이 아니다. */
    @Volatile
    private var drainTriggerLogged = false

    @Scheduled(fixedDelayString = "PT5S")
    fun run() {
        val stopping = runCatching { metadata.isStopping() }
            .onSuccess { lastFailure = null }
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
        // 옮긴 뒤 밀린 행·발화를 DB 에 쓰는 데는 마감이 없다. 공용 스케줄러 스레드를 거기 묶지 않는다. 두 번째부터는 곧바로 끝난다
        Thread.ofVirtual().name("transcription-drain").start {
            streamHandler.drainAll(CONTROL_PLANE_NOTICE)
        }
    }

    /** 아직 ALB 가 나를 보내는 중이면 null. */
    private fun leftLoadBalancer(): AlbExit? {
        val since = stoppingSince ?: clock.instant().also { stoppingSince = it }
        val out = runCatching { metadata.isOutOfLoadBalancer() }.getOrElse {
            warnAlbOnce("ALB 이탈 조회 실패: exception={}", it.javaClass.simpleName)
            return AlbExit.UNKNOWN
        }
        if (out) return AlbExit.CONFIRMED
        if (Duration.between(since, clock.instant()) < ALB_WAIT) return null
        warnAlbOnce("ALB 이탈 확인 실패: reason=timeout, elapsedMs={}", ALB_WAIT.toMillis())
        return AlbExit.TIMED_OUT
    }

    /** 녹음은 셋 다에서 옮긴다. 노트 토픽·채팅을 먼저 닫는 것은 [CONFIRMED] 에서만이다. */
    private enum class AlbExit(val trigger: String) {
        CONFIRMED("control_plane"),
        UNKNOWN("alb_unknown"),
        TIMED_OUT("alb_timeout"),
    }

    /**
     * 드레인을 연 길을 남긴다. `control_plane` 이 정상이고 나머지는 폴백이다 — ALB 조회 권한이 빠지거나 제어면 감지를 통째로 놓쳐
     * 매번 폴백으로 가도 녹음은 이어지므로, 이 줄이 없으면 그 사실이 어디에도 안 보인다.
     */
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

    /** 호출 스레드를 오래 막는다. 채팅 펌프의 종료 창 예약이 먼저 돌도록 그 뒤에 둔다(`AgentChatStreamPump.onShutdown`). */
    @Order(Ordered.LOWEST_PRECEDENCE)
    @EventListener(ContextClosedEvent::class)
    fun onShutdown() {
        logDrainTrigger(SHUTDOWN_TRIGGER, STOP_NOTICE)
        streamHandler.drainAll(STOP_NOTICE)
    }

    private companion object {
        /** 제어면 신호 없이 종료 신호(SIGTERM)에서 처음 옮긴다. ECS 에서는 감지를 놓쳤다는 뜻이다. */
        const val SHUTDOWN_TRIGGER = "shutdown"

        /** 제어면 `STOPPED` 뒤 ALB draining 까지 최대 32초 + 여유. 넘겨 옮겨도 ALB 가 끊기까지 55초 넘게 남는다. */
        val ALB_WAIT: Duration = Duration.ofSeconds(40)

        /**
         * ALB 가 나를 draining 으로 돌린 뒤 소켓을 끊기까지(해제 지연 60초 − 묻는 주기 5초). 대상 목록에서 아예 빠진 것을 처음 봤다면
         * 해제 지연이 이미 끝난 뒤라 이만큼 남지 않는다 — draining 60초를 통째로 놓쳤을 때만 그렇다.
         */
        val CONTROL_PLANE_NOTICE: Duration = Duration.ofSeconds(55)

        /**
         * 처음 compose stop_grace_period 30초에서 옮긴 뒤 행·발화를 쓸 몫(5초)을 뺀 값이다. ECS stopTimeout 은 60초다(APP-1627). 드레인 뒤
         * 종료 단계(단계마다 최대 40초, `spring.lifecycle.timeout-per-shutdown-phase`)가 다 차면 60초를 넘어 SIGKILL 이 남은 SSE·요청을 끊을 수
         * 있다. 평소 SIGTERM 에서 종료까지는 몇 초이고, ECS 에서는 제어면 신호가 먼저 온다.
         */
        val STOP_NOTICE: Duration = Duration.ofSeconds(25)
    }
}
