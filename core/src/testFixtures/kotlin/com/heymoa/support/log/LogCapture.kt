package com.heymoa.support.log

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import org.slf4j.LoggerFactory
import kotlin.reflect.KClass

class LogCapture(type: KClass<*>) : AutoCloseable {
    private val logger = LoggerFactory.getLogger(type.java) as Logger
    private val appender = ListAppender<ILoggingEvent>().apply { start() }

    init {
        logger.addAppender(appender)
    }

    fun lines(event: String, level: Level? = null): List<String> = appender.list.toList()
        .filter { it.formattedMessage.startsWith("$event:") && (level == null || it.level == level) }
        .map { it.formattedMessage }

    fun messages(): List<String> = appender.list.map { it.formattedMessage }

    override fun close() {
        logger.detachAppender(appender)
        appender.stop()
    }
}
