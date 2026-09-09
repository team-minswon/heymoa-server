package com.heymoa.project.infra

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.heymoa.support.AbstractIntegrationTest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate

class ProjectAnalysisLifecycleLogIT(
    private val lifecycle: ProjectAnalysisLifecycleLog,
    private val transactions: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    @Test
    fun `롤백은 완료 로그를 남기지 않고 커밋 뒤에만 저장 완료가 보입니다`() {
        val logger = LoggerFactory.getLogger(ProjectAnalysisLifecycleLog::class.java) as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        logger.addAppender(appender)
        try {
            TransactionTemplate(transactions).executeWithoutResult {
                lifecycle.captured("0RJATGCFKFR6Z", "0RJATGCAYH87H")
                assertThat(appender.list).isEmpty()
                it.setRollbackOnly()
            }
            assertThat(appender.list).isEmpty()
            TransactionTemplate(transactions).executeWithoutResult {
                lifecycle.captured("0RJATGCFKFR6Z", "0RJATGCAYH87H")
                assertThat(appender.list).isEmpty()
            }
            assertThat(appender.list).hasSize(1)
            assertThat(
                appender.list.single().formattedMessage,
            ).contains("analysisRequestId=0RJATGCFKFR6Z", "projectId=0RJATGCAYH87H")
        } finally {
            logger.detachAppender(appender)
            appender.stop()
        }
    }
}
