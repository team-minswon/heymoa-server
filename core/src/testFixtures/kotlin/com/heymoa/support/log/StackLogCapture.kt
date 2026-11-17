package com.heymoa.support.log

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.classic.spi.ThrowableProxyUtil
import ch.qos.logback.core.read.ListAppender
import org.slf4j.LoggerFactory
import kotlin.reflect.KClass

class StackLogCapture(type: KClass<*>) : AutoCloseable {
    private val logger = LoggerFactory.getLogger(type.java) as Logger
    private val appender = object : ListAppender<ILoggingEvent>() {
        // logback 은 MDC 를 처음 읽는 스레드에서 붙입니다. 줄을 남긴 스레드에서 붙들어야 합니다
        override fun append(event: ILoggingEvent) {
            event.prepareForDeferredProcessing()
            super.append(event)
        }
    }.apply { start() }

    init {
        logger.addAppender(appender)
    }

    val events: List<ILoggingEvent> get() = appender.list.toList()

    fun rendered(): String = events.joinToString("\n") { event ->
        event.formattedMessage + (event.throwableProxy?.let { "\n" + ThrowableProxyUtil.asString(it) } ?: "")
    }

    override fun close() {
        logger.detachAppender(appender)
        appender.stop()
    }
}
