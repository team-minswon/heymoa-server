package com.heymoa.project.infra

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager

class ProjectAnalysisLifecycleLogTest {
    private val lifecycle = ProjectAnalysisLifecycleLog()
    private val logger = LoggerFactory.getLogger(ProjectAnalysisLifecycleLog::class.java) as Logger
    private val appender = ListAppender<ILoggingEvent>()

    @BeforeEach
    fun setUp() {
        appender.start()
        logger.addAppender(appender)
        TransactionSynchronizationManager.initSynchronization()
    }

    @AfterEach
    fun tearDown() {
        TransactionSynchronizationManager.clearSynchronization()
        logger.detachAppender(appender)
        appender.stop()
    }

    @Test
    fun `롤백되면 완료 로그를 남기지 않는다`() {
        lifecycle.captured("0RJATGCFKFR6Z", "0RJATGCAYH87H")

        assertThat(appender.list).isEmpty()
        TransactionSynchronizationManager.getSynchronizations().forEach {
            it.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK)
        }
        assertThat(appender.list).isEmpty()
    }

    @Test
    fun `커밋 뒤에만 저장 완료 로그가 보인다`() {
        lifecycle.captured("0RJATGCFKFR6Z", "0RJATGCAYH87H")

        assertThat(appender.list).isEmpty()
        TransactionSynchronizationManager.getSynchronizations().forEach { it.afterCommit() }
        assertThat(appender.list.single().formattedMessage)
            .contains("analysisRequestId=0RJATGCFKFR6Z", "projectId=0RJATGCAYH87H")
    }
}
