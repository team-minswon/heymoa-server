package com.heymoa.shared.infra

import org.slf4j.LoggerFactory
import org.springframework.dao.DataAccessException
import org.springframework.transaction.TransactionException
import org.springframework.util.ErrorHandler
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap

/**
 * `@Scheduled` 작업 밖으로 새어 나온 예외를 남기는 한 자리다. `@Scheduled` 를 돌리는 스케줄러 풀마다 건다.
 *
 * Spring 기본 처리기는 매 판을 `ERROR` + 스택으로 남긴다. 1초 주기 작업이 DB 장애 조치 90초 동안 실패하면 인스턴스마다
 * 90줄이 쌓여 오류 알림을 채우고, 어느 작업인지도 줄에 없다. 여기서는 작업 이름을 싣고 같은 실패는 [repeatAfter] 에 한 번만 남긴다.
 *
 * - DB·트랜잭션 예외는 다음 판이 다시 시도하는 일시 장애라 `WARN` 이고 스택을 붙이지 않는다.
 * - 그 밖은 우리 결함이라 `ERROR` + 스택이다. 실패가 이어지면 [repeatAfter] 마다 다시 울린다.
 *
 * 작업이 자기 어휘로 실패를 남기고 싶으면 지금처럼 안에서 잡는다. 여기는 아무도 안 잡은 것의 그물이다.
 */
class ScheduledTaskErrorHandler(
    private val repeatAfter: Duration = Duration.ofMinutes(10),
    private val nanoTime: () -> Long = System::nanoTime,
) : ErrorHandler {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 실패 서명(작업 + 예외 이름)마다 마지막으로 남긴 시각. 작업 수 × 예외 종류라 작다. */
    private val lastLoggedAt = ConcurrentHashMap<String, Long>()

    override fun handleError(t: Throwable) {
        val task = taskOf(t)
        val exception = t.javaClass.simpleName
        val now = nanoTime()
        val previous = lastLoggedAt.put("$task:$exception", now)
        if (previous != null && now - previous < repeatAfter.toNanos()) {
            // 억제하는 동안은 시각을 밀지 않는다. 밀면 계속 실패하는 작업이 영영 조용해진다
            lastLoggedAt["$task:$exception"] = previous
            return
        }
        if (t is DataAccessException || t is TransactionException) {
            log.warn("스케줄 작업 실패: task={}, exception={}", task, exception)
        } else {
            log.error("스케줄 작업 실패: task={}, exception={}", task, exception, t)
        }
    }

    /** 스택의 가장 바깥 우리 코드가 그 작업이다(`@Scheduled` 어댑터나 풀에 직접 얹은 람다). */
    private fun taskOf(t: Throwable): String = t.stackTrace
        .lastOrNull { it.className.startsWith("com.heymoa.") }
        ?.className
        ?.substringAfterLast('.')
        ?.substringBefore('$')
        ?: "unknown"
}
