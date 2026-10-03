package com.heymoa.proposal.presentation.scheduler

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.heymoa.proposal.application.PublishTranscriptAnalysisRunService
import com.heymoa.proposal.infra.TranscriptAnalysisPublishProperties
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.mockk.every
import io.mockk.mockk
import org.slf4j.LoggerFactory
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler

class TranscriptAnalysisPublishSchedulerLogTest :
    DescribeSpec({
        val secret = "외부 응답 본문 SECRET"

        fun <T> capture(block: (ListAppender<ILoggingEvent>) -> T): T {
            val logger = LoggerFactory.getLogger(TranscriptAnalysisPublishScheduler::class.java) as Logger
            val appender = ListAppender<ILoggingEvent>().apply { start() }
            logger.addAppender(appender)
            try {
                return block(appender)
            } finally {
                logger.detachAppender(appender)
            }
        }

        describe("발행 tick 이 실패하면") {
            it("예외 이름만 WARN 으로 남기고 메시지와 스택은 남기지 않는다") {
                val service = mockk<PublishTranscriptAnalysisRunService>()
                every { service(any()) } throws IllegalStateException(secret)
                val scheduler = TranscriptAnalysisPublishScheduler(
                    service,
                    TranscriptAnalysisPublishProperties(batchSize = 5),
                    mockk<ThreadPoolTaskScheduler>(),
                )

                capture { appender ->
                    scheduler.tick()

                    appender.list.size shouldBe 1
                    val event = appender.list.single()
                    event.level shouldBe Level.WARN
                    event.throwableProxy shouldBe null
                    event.formattedMessage shouldContain "exception=IllegalStateException"
                    event.formattedMessage shouldNotContain "SECRET"
                }
            }

            it("같은 실패가 이어지면 한 번만 남기고 성공 뒤 다시 실패하면 또 남긴다") {
                val service = mockk<PublishTranscriptAnalysisRunService>()
                var fail = true
                every { service(any()) } answers { if (fail) error(secret) }
                val scheduler = TranscriptAnalysisPublishScheduler(
                    service,
                    TranscriptAnalysisPublishProperties(batchSize = 5),
                    mockk<ThreadPoolTaskScheduler>(),
                )

                capture { appender ->
                    repeat(3) { scheduler.tick() }
                    appender.list.size shouldBe 1

                    fail = false
                    scheduler.tick()
                    fail = true
                    scheduler.tick()
                    appender.list.size shouldBe 2
                }
            }
        }
    })
