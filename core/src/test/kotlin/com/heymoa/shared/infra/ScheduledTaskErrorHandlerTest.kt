package com.heymoa.shared.infra

import ch.qos.logback.classic.Level
import com.heymoa.support.log.LogCapture
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.springframework.dao.DataAccessResourceFailureException
import java.time.Duration

class ScheduledTaskErrorHandlerTest :
    DescribeSpec({
        val event = "스케줄 작업 실패"

        it("DB 예외는 스택 없이 WARN 한 줄로 남기고 작업 이름을 싣는다") {
            LogCapture(ScheduledTaskErrorHandler::class).use { logs ->
                ScheduledTaskErrorHandler().handleError(DataAccessResourceFailureException("db down"))

                logs.lines(event, Level.WARN) shouldBe
                    listOf("$event: task=ScheduledTaskErrorHandlerTest, exception=DataAccessResourceFailureException")
                logs.lines(event, Level.ERROR) shouldHaveSize 0
            }
        }

        it("그 밖의 예외는 ERROR 로 남긴다") {
            LogCapture(ScheduledTaskErrorHandler::class).use { logs ->
                ScheduledTaskErrorHandler().handleError(IllegalStateException("깨진 상태"))

                logs.lines(event, Level.ERROR) shouldHaveSize 1
            }
        }

        // 1초 주기 작업이 장애 동안 판마다 실패한다. 줄마다 남기면 진짜 오류가 묻힌다
        it("같은 작업의 같은 실패는 억제 시간 안에 한 번만 남기고, 지나면 다시 남긴다") {
            var now = 0L
            val handler = ScheduledTaskErrorHandler(repeatAfter = Duration.ofMinutes(10), nanoTime = { now })
            LogCapture(ScheduledTaskErrorHandler::class).use { logs ->
                repeat(3) {
                    handler.handleError(IllegalStateException("깨진 상태"))
                    now += Duration.ofMinutes(4).toNanos()
                }
                // 0분에 남기고 4·8분은 억제한다. 억제가 시각을 밀지 않으므로 12분에는 다시 남긴다
                logs.lines(event, Level.ERROR) shouldHaveSize 1
                handler.handleError(IllegalStateException("깨진 상태"))
                logs.lines(event, Level.ERROR) shouldHaveSize 2
            }
        }

        it("예외 종류가 다르면 따로 남긴다") {
            LogCapture(ScheduledTaskErrorHandler::class).use { logs ->
                val handler = ScheduledTaskErrorHandler()
                handler.handleError(IllegalStateException("깨진 상태"))
                handler.handleError(IllegalArgumentException("잘못된 값"))

                logs.lines(event, Level.ERROR) shouldHaveSize 2
            }
        }
    })
