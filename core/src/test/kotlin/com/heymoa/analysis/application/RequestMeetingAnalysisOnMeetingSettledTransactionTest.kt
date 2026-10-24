package com.heymoa.analysis.application

import com.heymoa.diarization.application.event.DiarizationCompletedEvent
import com.heymoa.note.application.event.NoteMeetingEndedEvent
import com.heymoa.shared.infra.AnalysisProperties
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.task.SyncTaskExecutor
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.annotation.EnableTransactionManagement
import org.springframework.transaction.support.AbstractPlatformTransactionManager
import org.springframework.transaction.support.DefaultTransactionStatus
import org.springframework.transaction.support.TransactionTemplate

/**
 * 녹음 → 분석의 이음매를 **실제 트랜잭션 경계**로 본다. 테스트 프로필은 `analysis.auto-request: false` 라 IT 가 이 계기를
 * 지나지 않는다. DB 도 스프링 부트 컨텍스트도 없다 -- 무동작 트랜잭션 관리자가 커밋·롤백 동기화만 흉내 낸다.
 */
class RequestMeetingAnalysisOnMeetingSettledTransactionTest {
    @Configuration
    @EnableTransactionManagement
    class Config {
        @Bean
        fun handler() = mockk<RequestMeetingAnalysisHandler>(relaxed = true)

        @Bean
        fun listener(handler: RequestMeetingAnalysisHandler) = RequestMeetingAnalysisOnMeetingSettled(
            handler,
            mockk(),
            mockk<AnalysisProperties> { every { autoRequest } returns true },
            SyncTaskExecutor(),
        )

        @Bean
        fun transactionManager(): PlatformTransactionManager = object : AbstractPlatformTransactionManager() {
            override fun doGetTransaction(): Any = Any()

            override fun doBegin(transaction: Any, definition: TransactionDefinition) = Unit

            override fun doCommit(status: DefaultTransactionStatus) = Unit

            override fun doRollback(status: DefaultTransactionStatus) = Unit
        }
    }

    private fun withContext(block: (AnnotationConfigApplicationContext, RequestMeetingAnalysisHandler) -> Unit) =
        AnnotationConfigApplicationContext(Config::class.java).use { context ->
            block(context, context.getBean(RequestMeetingAnalysisHandler::class.java))
        }

    @Test
    fun `회의 종료와 화자 분리 완료는 커밋된 뒤에만 분석 요청으로 넘어간다`() = withContext { context, handler ->
        val template = TransactionTemplate(context.getBean(PlatformTransactionManager::class.java))

        template.executeWithoutResult {
            context.publishEvent(NoteMeetingEndedEvent("N-1"))
            context.publishEvent(DiarizationCompletedEvent("N-2"))
            // 커밋 전에는 요청이 아직 안 보이는 노트 상태를 읽으러 간다
            verify(exactly = 0) { handler.request(any()) }
        }

        verify(exactly = 1) { handler.request("N-1") }
        verify(exactly = 1) { handler.request("N-2") }
        verify(exactly = 1) { handler.requestEnrichment("N-2") }
    }

    @Test
    fun `트랜잭션이 롤백되면 분석을 요청하지 않는다`() = withContext { context, handler ->
        val template = TransactionTemplate(context.getBean(PlatformTransactionManager::class.java))

        template.executeWithoutResult { status ->
            context.publishEvent(NoteMeetingEndedEvent("N-1"))
            context.publishEvent(DiarizationCompletedEvent("N-2"))
            status.setRollbackOnly()
        }

        verify(exactly = 0) { handler.request(any()) }
        verify(exactly = 0) { handler.requestEnrichment(any()) }
    }
}
