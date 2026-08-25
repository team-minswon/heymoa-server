package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.TurnFailureCode
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Duration

/**
 * 좀비 턴을 걷는다.
 *
 * **릴레이가 인프로세스다.** 프로세스가 죽으면 턴 자체가 죽고 `IN_PROGRESS` 행만 남는다.
 * 브라우저는 그것을 「도는 턴이 있다」로 읽어 **영원히 도는 스피너**를 본다 — 이 워치독이
 * 없으면 그 상태에서 빠져나올 길이 없다.
 *
 * 판정 기준이 **「마지막 진전 이후 경과」**다. 「총 실행 시간」이면 오래 도는 정상 턴을 죽인다.
 *
 * **죽은 턴을 자동으로 다시 돌리지 않는다.** 재시도는 사용자 명령이다 — 자동으로 돌리면 같은
 * 실패를 반복하고, 사용자가 안 시킨 모델 호출에 돈이 나간다.
 */
@Service
class FailStaleAgentChatTurnsService(
    private val turnRepository: AgentChatTurnRepository,
    private val eventPublishHandler: AgentChatEventPublishHandler,
    private val eventBuffer: AgentChatEventBuffer,
    private val eventLog: AgentChatEventLog,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 걷은 턴 수를 돌려준다. */
    operator fun invoke(): Int {
        val now = clock.instant()
        val swept = turnRepository.failStale(now.minus(STALE_WINDOW), now)

        // **끝냈으면 반드시 쏜다.** 안 쏘면 붙어 있던 구독자가 하트비트만 받으며 절대 상한까지
        // 스피너를 본다 — 턴은 이미 죽었는데 화면만 모른다.
        swept.forEach { turn ->
            val code = TurnFailureCode.TURN_TIMEOUT
            eventPublishHandler.publish(
                turn.chatId,
                EVENT_TURN_FAILED,
                """{"turnId":"${turn.id}","code":"${code.name}","retryable":${code.retryable}}""",
            )
        }
        if (swept.isNotEmpty()) {
            log.warn("진전 없는 턴을 정리했습니다: count={}, staleWindowSeconds={}", swept.size, STALE_WINDOW.seconds)
        }

        // 같은 tick 에 조용한 대화의 버퍼도 비운다. 별도 스케줄러를 두지 않는다.
        val evicted = eventBuffer.evictIdle()
        if (evicted > 0) log.info("조용한 대화의 이벤트 버퍼를 정리했습니다: count={}", evicted)

        // 로그도 같은 tick 에 걷는다. **버퍼와 판정이 다르다** — 버퍼는 「구독자가 없고
        // 조용하다」이고, 로그는 「도는 턴이 없고 조용하다」다. 승인 카드를 띄운 채 오래 나갔다
        // 온 사람은 구독이 끊겨 있어도 **재개할 때 답의 앞부분이 필요하다.**
        val trimmed = eventLog.deleteSettledBefore(now.minus(InMemoryAgentChatEventLog.LOG_RETENTION))
        if (trimmed > 0) log.info("확정된 대화의 이벤트 로그를 정리했습니다: count={}", trimmed)

        return swept.size
    }

    companion object {
        /**
         * 진전이 이만큼 멈추면 걷는다. **안 잰 값이다** — 「돌아왔을 때 이어 보고 싶은 최대
         * 공백」을 잰 적이 없다.
         *
         * 이 값을 받치는 것은 upstream 유휴 read timeout **60초** 하나다. 그보다 오래 아무
         * 진전이 없으면 릴레이가 이미 끊겨 있다.
         *
         * **좁히면 정상적인 긴 턴을 죽이고 넓히면 무한 스피너가 길어진다.** 창 안의 스피너는
         * 트레이드오프이지 버그가 아니다.
         */
        val STALE_WINDOW: Duration = Duration.ofMinutes(5)

        private const val EVENT_TURN_FAILED = "turn_failed"
    }
}
