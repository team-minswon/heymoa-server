package com.heymoa.diarization.application

import com.heymoa.diarization.application.event.DiarizationJobCreatedEvent
import com.heymoa.support.diarization.ManualExecutor
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.annotation.EnableTransactionManagement
import org.springframework.transaction.support.AbstractPlatformTransactionManager
import org.springframework.transaction.support.DefaultTransactionStatus
import org.springframework.transaction.support.TransactionTemplate

/**
 * 「커밋된 뒤에만 깨운다」를 애너테이션이 아니라 **실제 트랜잭션 경계**로 확인한다.
 * DB 도 스프링 부트 컨텍스트도 없다 -- 무동작 트랜잭션 관리자가 커밋·롤백 동기화만 흉내 낸다.
 */
class DiarizationAssemblyKickTransactionTest {
    @Configuration
    @EnableTransactionManagement
    class Config {
        @Bean
        fun executor() = ManualExecutor()

        @Bean
        fun drainer(executor: ManualExecutor) = DiarizationAssemblyDrainer(executor, 2) { false }

        @Bean
        fun kick(drainer: DiarizationAssemblyDrainer) = DiarizationAssemblyKick(drainer)

        @Bean
        fun transactionManager(): PlatformTransactionManager = object : AbstractPlatformTransactionManager() {
            override fun doGetTransaction(): Any = Any()

            override fun doBegin(transaction: Any, definition: org.springframework.transaction.TransactionDefinition) =
                Unit

            override fun doCommit(status: DefaultTransactionStatus) = Unit

            override fun doRollback(status: DefaultTransactionStatus) = Unit
        }
    }

    private fun <T> withContext(block: (AnnotationConfigApplicationContext) -> T): T =
        AnnotationConfigApplicationContext(Config::class.java).use(block)

    private val event = DiarizationJobCreatedEvent("note-1", "job-1")

    @Test
    fun `잡을 만든 트랜잭션이 커밋되면 조립 실행기를 깨운다`() = withContext { context ->
        val executor = context.getBean(ManualExecutor::class.java)
        val template = TransactionTemplate(context.getBean(PlatformTransactionManager::class.java))

        template.executeWithoutResult {
            context.publishEvent(event)
            // 커밋 전에는 조립기가 아직 안 보이는 행을 집으러 간다
            assertThat(executor.pending).isEmpty()
        }

        assertThat(executor.pending).hasSize(1)
    }

    @Test
    fun `트랜잭션이 롤백되면 깨우지 않는다`() = withContext { context ->
        val executor = context.getBean(ManualExecutor::class.java)
        val template = TransactionTemplate(context.getBean(PlatformTransactionManager::class.java))

        template.executeWithoutResult { status ->
            context.publishEvent(event)
            status.setRollbackOnly()
        }

        assertThat(executor.pending).isEmpty()
    }
}
