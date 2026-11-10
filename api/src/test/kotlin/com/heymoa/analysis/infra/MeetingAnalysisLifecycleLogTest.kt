package com.heymoa.analysis.infra

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.slf4j.LoggerFactory
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

private val REQUESTED_AT = Instant.parse("2026-09-29T01:00:00Z")

/** 종결 로그의 `elapsedSeconds` 는 요청 보관부터 종결까지다. 대기 SLO 의 SLI 라 LogQL 이 이 키로 뽑는다. */
class MeetingAnalysisLifecycleLogTest :
    DescribeSpec({
        val logger = LoggerFactory.getLogger(MeetingAnalysisLifecycleLog::class.java) as Logger
        val appender = ListAppender<ILoggingEvent>()
        val lifecycle = MeetingAnalysisLifecycleLog(Clock.fixed(REQUESTED_AT.plusSeconds(318), ZoneOffset.UTC))

        beforeTest {
            appender.list.clear()
            appender.start()
            logger.addAppender(appender)
        }
        afterTest { logger.detachAppender(appender) }

        describe("분석 요청이 종결되면") {
            it("종결 저장 로그에 요청부터 걸린 초를 싣는다") {
                lifecycle.completed("0HZX2K7M9Q4AC", "0HZX2K7M9Q4AB", "0HZX2K7M9Q4AD", 2, 1, REQUESTED_AT)

                val message = appender.list.single().formattedMessage
                message shouldContain "elapsedSeconds=318"
                message shouldContain "analysisRequestId=0HZX2K7M9Q4AC"
                message shouldContain "succeededRegionCount=2, failedRegionCount=1"
            }

            it("콜백 거절 로그에도 싣는다") {
                lifecycle.rejected("0HZX2K7M9Q4AC", "0HZX2K7M9Q4AB", REQUESTED_AT)

                appender.list.single().formattedMessage shouldContain "elapsedSeconds=318"
            }
        }

        describe("요청 만료는") {
            it("커밋 뒤 ERROR로 기록한다") {
                TransactionSynchronizationManager.initSynchronization()
                try {
                    lifecycle.expired(2)
                    appender.list shouldHaveSize 0
                    TransactionSynchronizationManager.getSynchronizations().forEach { it.afterCommit() }
                    val event = appender.list.single()
                    event.level shouldBe Level.ERROR
                    event.formattedMessage shouldBe "회의 분석 요청 만료 기록 완료: count=2"
                } finally {
                    TransactionSynchronizationManager.clearSynchronization()
                }
            }
        }

        describe("보관 로그는") {
            it("종결이 아니라 걸린 시간을 싣지 않는다") {
                lifecycle.captured("0HZX2K7M9Q4AC", "0HZX2K7M9Q4AB")

                appender.list.single().formattedMessage shouldNotContain "elapsedSeconds"
            }
        }
    })
