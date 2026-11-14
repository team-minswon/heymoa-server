package com.heymoa.support

import com.heymoa.proposal.application.PublishTranscriptAnalysisRunService
import com.heymoa.proposal.application.TranscriptAnalysisRunQueryDao
import com.heymoa.proposal.application.dto.TranscriptAnalysisPublishBacklogProjection
import com.heymoa.proposal.infra.TranscriptAnalysisPublishProperties
import com.heymoa.shared.infra.ANALYSIS_DISPATCH_EXECUTOR
import com.heymoa.support.postgres.TranscriptAnalysisPublishDrainExtension
import io.kotest.assertions.throwables.shouldNotThrowAny
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.string.shouldContain
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.springframework.context.support.GenericApplicationContext
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import java.time.Duration

class DrainExtensionsTest :
    DescribeSpec({
        it("분석 전송이 남은 채 시한을 넘기면 실패하고 비워진 뒤에만 다음 검사를 허용한다") {
            val executor = ThreadPoolTaskExecutor()
            executor.initialize()
            val context = GenericApplicationContext().apply {
                beanFactory.registerSingleton(ANALYSIS_DISPATCH_EXECUTOR, executor)
                refresh()
            }
            val extension = AnalysisDispatchDrainExtension()
            try {
                executor.threadPoolExecutor.queue.add(Runnable {})

                shouldThrow<AssertionError> {
                    extension.drain(context, "다음 검사", Duration.ZERO)
                }.message shouldContain "다음 검사"

                executor.threadPoolExecutor.queue.clear()
                shouldNotThrowAny { extension.drain(context, "다음 검사", Duration.ofSeconds(1)) }
            } finally {
                context.close()
                executor.shutdown()
            }
        }

        it("발행 대기가 남은 채 시한을 넘기면 실패하고 대기가 없어야 다음 검사를 허용한다") {
            val query = mockk<TranscriptAnalysisRunQueryDao>()
            val publisher = mockk<PublishTranscriptAnalysisRunService>()
            val properties = TranscriptAnalysisPublishProperties(batchSize = 1)
            GenericApplicationContext().use { context ->
                context.beanFactory.registerSingleton("query", query)
                context.beanFactory.registerSingleton("publisher", publisher)
                context.beanFactory.registerSingleton("properties", properties)
                context.refresh()
                val extension = TranscriptAnalysisPublishDrainExtension()
                every { query.findPublishBacklog() } returns TranscriptAnalysisPublishBacklogProjection(1, null)

                val thrown = shouldThrow<AssertionError> {
                    extension.drain(context, "다음 검사", Duration.ZERO)
                }
                thrown.message shouldContain "다음 검사"
                thrown.message shouldContain "pending=1"

                every { query.findPublishBacklog() } returns TranscriptAnalysisPublishBacklogProjection(0, null)
                shouldNotThrowAny { extension.drain(context, "다음 검사", Duration.ZERO) }
                verify(exactly = 0) { publisher(any()) }
            }
        }
    })
