package com.heymoa.support.log

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import org.slf4j.LoggerFactory
import kotlin.reflect.KClass

/**
 * 한 클래스의 로그 줄을 모은다. 운영 Loki 가 받는 줄과 같은 `formattedMessage` 를 본다.
 *
 * `use` 로 감싸서 떼는 것을 잊지 않게 한다. 로거는 프로세스 전역이라 안 떼면 다음 테스트의 줄까지 모은다.
 */
class LogCapture(type: KClass<*>) : AutoCloseable {
    private val logger = LoggerFactory.getLogger(type.java) as Logger
    private val appender = ListAppender<ILoggingEvent>().apply { start() }

    init {
        logger.addAppender(appender)
    }

    /** [event] 로 시작하는 줄. 사건 이름은 `사건: key=value` 의 앞부분이다. */
    fun lines(event: String, level: Level? = null): List<String> = appender.list.toList()
        .filter { it.formattedMessage.startsWith("$event:") && (level == null || it.level == level) }
        .map { it.formattedMessage }

    /** 모은 줄 전부. 어떤 값이 어느 줄에도 없음을 단언할 때 쓴다. */
    fun messages(): List<String> = appender.list.map { it.formattedMessage }

    override fun close() {
        logger.detachAppender(appender)
        appender.stop()
    }
}
