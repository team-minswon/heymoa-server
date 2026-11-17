package com.heymoa.shared.infra

import org.slf4j.LoggerFactory
import org.springframework.dao.DataAccessException
import org.springframework.transaction.TransactionException
import org.springframework.util.ErrorHandler
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap

/** `@Scheduled` 밖으로 샌 예외를 남깁니다. Spring 기본 처리기는 매 판 ERROR + 스택이라, 작업 이름을 싣고 같은 실패는 [repeatAfter] 에 한 번만 남깁니다. */
class ScheduledTaskErrorHandler(
    private val repeatAfter: Duration = Duration.ofMinutes(10),
    private val nanoTime: () -> Long = System::nanoTime,
) : ErrorHandler {
    private val log = LoggerFactory.getLogger(javaClass)

    private val lastLoggedAt = ConcurrentHashMap<String, Long>()

    override fun handleError(t: Throwable) {
        val task = taskOf(t)
        val exception = t.javaClass.simpleName
        val now = nanoTime()
        val previous = lastLoggedAt.put("$task:$exception", now)
        if (previous != null && now - previous < repeatAfter.toNanos()) {
            lastLoggedAt["$task:$exception"] = previous
            return
        }
        if (t is DataAccessException || t is TransactionException) {
            log.warn("스케줄 작업 실패: task={}, exception={}", task, exception)
        } else {
            log.error("스케줄 작업 실패: task={}, exception={}", task, exception, t)
        }
    }

    private fun taskOf(t: Throwable): String = t.stackTrace
        .lastOrNull { it.className.startsWith("com.heymoa.") }
        ?.className
        ?.substringAfterLast('.')
        ?.substringBefore('$')
        ?: "unknown"
}
