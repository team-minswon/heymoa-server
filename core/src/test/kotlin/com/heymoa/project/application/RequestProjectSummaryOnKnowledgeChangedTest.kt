package com.heymoa.project.application

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.heymoa.project.application.event.ProjectKnowledgeChangedEvent
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.shared.infra.AnalysisProperties
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.slf4j.LoggerFactory
import org.springframework.core.task.TaskExecutor
import org.springframework.core.task.TaskRejectedException
import org.springframework.dao.CannotAcquireLockException
import org.springframework.scheduling.TaskScheduler
import java.net.URI
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.ScheduledFuture

/**
 * 접수가 경합으로 끝내 실패하거나 큐가 거부해도 요약은 시간을 두고 다시 요청된다(APP-833). 재요청은 이벤트가 아니라 실행
 * 시점의 최신 판을 읽는 멱등 호출이라, 마지막 변경의 재요청 하나만 살아남으면 요약은 최신으로 간다.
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

        val now = Instant.parse("2026-10-02T01:00:00Z")
        val clock = Clock.fixed(now, ZoneOffset.UTC)
        val properties = AnalysisProperties(
            ai = AnalysisProperties.AiProperties(URI("http://localhost:8000"), URI("http://localhost:8080")),
            summaryRedispatchDelay = Duration.ofSeconds(2),
            summaryRedispatchRounds = 2,
        )
        val event = ProjectKnowledgeChangedEvent("0HZX2K7M9Q4AE", "0HZX2K7M9Q4AU")

        class Rig(failures: List<Throwable?>, rejectFirst: Int = 0, schedulerAccepts: Int = Int.MAX_VALUE) {
            val scheduled = mutableListOf<Pair<Runnable, Instant>>()
            val handler = mockk<RequestProjectSummaryHandler>()
            private var rejects = rejectFirst
            private val queue = ArrayDeque(failures)
            private var accepts = schedulerAccepts
            private val scheduler = mockk<TaskScheduler> {
                every { schedule(any<Runnable>(), any<Instant>()) } answers {
                    if (accepts-- <= 0) throw TaskRejectedException("scheduler shut down")
                    scheduled += firstArg<Runnable>() to secondArg<Instant>()
                    mockk<ScheduledFuture<*>>()
                }
            }
            private val executor = TaskExecutor {
                if (rejects > 0) {
                    rejects--
                    throw TaskRejectedException("queue full")
                }
                it.run()
            }
            val listener = RequestProjectSummaryOnKnowledgeChanged(handler, executor, scheduler, properties, clock)

            init {
                every { handler.request(any(), any()) } answers {
                    val next = if (queue.isEmpty()) null else queue.removeFirst()
                    if (next != null) throw next
                    null
                }
            }

            /** 예약된 재요청 하나를 돌린다. 시각은 예약 때 정한 값이라 시험이 기다리지 않는다. */
            fun runNextScheduled() = scheduled.removeFirst().first.run()
        }

        val lockFailure = { CannotAcquireLockException("could not serialize access") }

        describe("접수가 락 경합으로 소진되면") {
            it("간격 뒤로 재요청을 예약하고 ERROR 없이 WARN 하나만 남긴다") {
                val rig = Rig(listOf(lockFailure()))

                rig.listener.on(event)
                rig.runNextScheduled()

                rig.scheduled shouldHaveSize 1
                rig.scheduled[0].second shouldBe now.plus(Duration.ofSeconds(2))
                appender.list.filter { it.level == Level.ERROR }.shouldBeEmpty()
                val warn = appender.list.single { it.level == Level.WARN }
                warn.formattedMessage shouldContain event.projectId
                warn.formattedMessage shouldContain "exception=CannotAcquireLockException"
                warn.formattedMessage shouldContain "round=1"
                warn.formattedMessage shouldNotContain "reason="
            }

            it("예약된 재요청이 돌면 같은 이벤트로 접수를 다시 부른다") {
                val rig = Rig(listOf(lockFailure()))
                rig.listener.on(event)
                rig.runNextScheduled()

                rig.runNextScheduled()

                verify(exactly = 2) { rig.handler.request(event.projectId, event.requestedBy) }
                rig.scheduled.shouldBeEmpty()
            }

            it("재요청도 소진되면 상한까지 예약하고 그 뒤로는 포기를 남긴다") {
                val rig = Rig(List(10) { lockFailure() })

                rig.listener.on(event)
                rig.runNextScheduled()
                rig.runNextScheduled()
                rig.runNextScheduled()

                rig.scheduled.shouldBeEmpty()
                verify(exactly = 3) { rig.handler.request(event.projectId, event.requestedBy) }
                appender.list.filter { it.level == Level.ERROR }.shouldBeEmpty()
                appender.list.last { it.level == Level.WARN }.formattedMessage shouldContain
                    "개념 요약 재요청 포기: projectId=0HZX2K7M9Q4AE, round=2, exception=CannotAcquireLockException"
            }
        }

        describe("접수 executor 의 큐가 차서 거부하면") {
            it("같은 경로로 재요청을 예약하고 돌리면 접수한다") {
                val rig = Rig(emptyList(), rejectFirst = 1)

                rig.listener.on(event)
                rig.runNextScheduled()
                rig.scheduled shouldHaveSize 1
                verify(exactly = 0) { rig.handler.request(any(), any()) }
                rig.runNextScheduled()

                verify(exactly = 1) { rig.handler.request(event.projectId, event.requestedBy) }
                appender.list.filter { it.level == Level.ERROR }.shouldBeEmpty()
            }
        }

        describe("스케줄러가 예약을 거부하면(종료 중)") {
            it("예외를 밖으로 내보내지 않고 포기 WARN 을 남긴다") {
                val rig = Rig(listOf(lockFailure()), schedulerAccepts = 1)

                rig.listener.on(event)
                rig.runNextScheduled()

                rig.scheduled.shouldBeEmpty()
                appender.list.filter { it.level == Level.ERROR }.shouldBeEmpty()
                appender.list.last { it.level == Level.WARN }.formattedMessage shouldContain
                    "개념 요약 재요청 예약 실패: projectId=0HZX2K7M9Q4AE, round=1, exception=TaskRejectedException"
            }
        }

        describe("같은 프로젝트의 변경이 몰리면") {
            it("조용해진 뒤 마지막 변경으로 한 번만 요청한다") {
                val rig = Rig(emptyList())
                val last = event.copy(requestedBy = "0HZX2K7M9Q4AV")

                rig.listener.on(event)
                rig.listener.on(event)
                rig.listener.on(last)
                repeat(3) { rig.runNextScheduled() }

                verify(exactly = 1) { rig.handler.request(any(), any()) }
                verify(exactly = 1) { rig.handler.request(last.projectId, last.requestedBy) }
            }

            it("기다리는 중에 종료되면 바로 한 번 요청하고 남은 예약은 다시 요청하지 않는다") {
                val rig = Rig(emptyList())

                rig.listener.on(event)
                rig.listener.destroy()
                rig.runNextScheduled()

                verify(exactly = 1) { rig.handler.request(event.projectId, event.requestedBy) }
            }

            it("예약이 거부되면 예외를 내보내지 않고 WARN 을 남긴다") {
                val rig = Rig(emptyList(), schedulerAccepts = 0)

                rig.listener.on(event)

                appender.list.single().formattedMessage shouldContain
                    "개념 요약 요청 예약 실패: projectId=0HZX2K7M9Q4AE, exception=TaskRejectedException"
                verify(exactly = 0) { rig.handler.request(any(), any()) }
            }
        }

        describe("재요청할 일이 아닌 실패는") {
            it("접수하려던 판이 낡은 충돌은 WARN 이고 재요청하지 않는다") {
                val rig = Rig(listOf(ProjectKnowledgeConflictException()))

                rig.listener.on(event)
                rig.runNextScheduled()

                rig.scheduled.shouldBeEmpty()
                appender.list.map { it.level } shouldBe listOf(Level.WARN)
            }

            it("예상 못 한 실패는 ERROR 이고 재요청하지 않는다") {
                val rig = Rig(listOf(IllegalStateException("예상 못 한 실패")))

                rig.listener.on(event)
                rig.runNextScheduled()

                rig.scheduled.shouldBeEmpty()
                appender.list.filter { it.level == Level.ERROR } shouldHaveSize 1
            }
        }

        describe("접수가 성공하면") {
            it("예약도 로그도 남기지 않는다") {
                val rig = Rig(emptyList())

                rig.listener.on(event)
                rig.runNextScheduled()

                rig.scheduled.shouldBeEmpty()
                appender.list.shouldBeEmpty()
            }
        }
    })
