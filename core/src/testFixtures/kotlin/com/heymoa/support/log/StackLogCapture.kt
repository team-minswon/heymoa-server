package com.heymoa.support.log

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.classic.spi.ThrowableProxyUtil
import ch.qos.logback.core.read.ListAppender
import org.slf4j.LoggerFactory
import kotlin.reflect.KClass

/**
 * 한 클래스의 로그 이벤트를 통째로 모은다. [LogCapture] 는 메시지만 줘서 스택이 붙었는지 못 본다.
 */
class StackLogCapture(type: KClass<*>) : AutoCloseable {
    private val logger = LoggerFactory.getLogger(type.java) as Logger
    private val appender = object : ListAppender<ILoggingEvent>() {
        // MDC 는 처음 읽는 스레드에서 붙는다. 줄을 남긴 스레드에서 붙들어야 다른 스레드가 남긴 줄의 MDC 를 단언할 수 있다
        override fun append(event: ILoggingEvent) {
            event.prepareForDeferredProcessing()
            super.append(event)
        }
    }.apply { start() }

    init {
        logger.addAppender(appender)
    }

    val events: List<ILoggingEvent> get() = appender.list.toList()

    /** 운영 로그에 실리는 글 전부. 메시지와 스택(예외 메시지 포함)을 이어 붙인다. */
    fun rendered(): String = events.joinToString("\n") { event ->
        event.formattedMessage + (event.throwableProxy?.let { "\n" + ThrowableProxyUtil.asString(it) } ?: "")
    }

    override fun close() {
        logger.detachAppender(appender)
        appender.stop()
    }
}
