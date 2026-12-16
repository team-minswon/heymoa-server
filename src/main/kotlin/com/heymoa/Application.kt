package com.heymoa

import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.context.properties.ConfigurationPropertiesScan
import org.springframework.boot.runApplication

@SpringBootApplication
@ConfigurationPropertiesScan
class Application

fun main(args: Array<String>) {
    val log = LoggerFactory.getLogger(Application::class.java)
    Thread.setDefaultUncaughtExceptionHandler { thread, exception ->
        log.error("스레드 예외 미처리: thread={}", thread.name, exception)
    }
    if (MIGRATE_ONLY in args) return migrateOnly(args)
    runApplication<Application>(*args)
}
