package com.heymoa.project.application

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.heymoa.project.application.event.ProjectKnowledgeChangedEvent
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.every
import io.mockk.mockk
import org.slf4j.LoggerFactory
import org.springframework.core.task.TaskExecutor
import org.springframework.dao.CannotAcquireLockException

/**
 * 접수가 경합으로 끝내 실패해도 요약은 다음 변경 계기가 다시 요청한다. 그래서 ERROR 로 사람을 부르지 않고 WARN 으로 남긴다.
 * ERROR 는 예상 못 한 실패에만 남는다(APP-831).
 */
class RequestProjectSummaryOnKnowledgeChangedTest :
    DescribeSpec({
        val logger = LoggerFactory.getLogger(RequestProjectSummaryOnKnowledgeChanged::class.java) as Logger
        lateinit var appender: ListAppender<ILoggingEvent>

        beforeTest {
            appender = ListAppender<ILoggingEvent>().apply { start() }
            logger.addAppender(appender)
        }
        afterTest { logger.detachAppender(appender) }

        val inline = TaskExecutor { it.run() }
        val event = ProjectKnowledgeChangedEvent("0HZX2K7M9Q4AE", "0HZX2K7M9Q4AU")

        fun listener(failure: Throwable?): RequestProjectSummaryOnKnowledgeChanged {
            val handler = mockk<RequestProjectSummaryHandler>()
            if (failure == null) {
                every { handler.request(any(), any()) } returns null
            } else {
                every { handler.request(any(), any()) } throws failure
            }
            return RequestProjectSummaryOnKnowledgeChanged(handler, inline)
        }

        describe("요약 요청이 실패하면") {
            it("재시도가 소진된 동시성 실패는 WARN 이고 ERROR 가 없다") {
                listener(CannotAcquireLockException("could not serialize access")).on(event)

                appender.list.filter { it.level == Level.ERROR }.shouldBeEmpty()
                val warn = appender.list.single { it.level == Level.WARN }
                warn.formattedMessage shouldContain event.projectId
                warn.formattedMessage shouldContain "CannotAcquireLockException"
            }

            it("접수하려던 판이 낡은 충돌은 지금처럼 WARN 이다") {
                listener(ProjectKnowledgeConflictException()).on(event)

                appender.list.map { it.level } shouldBe listOf(Level.WARN)
            }

            it("예상 못 한 실패는 ERROR 다") {
                listener(IllegalStateException("예상 못 한 실패")).on(event)

                appender.list.filter { it.level == Level.ERROR } shouldHaveSize 1
            }

            it("성공하면 아무것도 남기지 않는다") {
                listener(null).on(event)

                appender.list.shouldBeEmpty()
            }
        }
    })
