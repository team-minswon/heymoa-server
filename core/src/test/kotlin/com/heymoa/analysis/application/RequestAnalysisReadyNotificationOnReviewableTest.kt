package com.heymoa.analysis.application

import ch.qos.logback.classic.Level
import com.heymoa.note.application.FollowupFlagsHandler
import com.heymoa.shared.application.dto.MeetingAnalysisFlow
import com.heymoa.shared.application.event.MeetingAnalysisChangedEvent
import com.heymoa.shared.domain.MeetingAnalysisFlowStatus
import com.heymoa.support.log.LogCapture
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.string.shouldContain
import io.mockk.every
import io.mockk.mockk
import java.time.Instant

class RequestAnalysisReadyNotificationOnReviewableTest :
    DescribeSpec({
        it("알림 요청이 실패하면 재시도가 없어 잃으므로 ERROR 로 남긴다") {
            val flags = mockk<FollowupFlagsHandler>()
            every { flags.read() } throws IllegalStateException("connection")
            val listener = RequestAnalysisReadyNotificationOnReviewable(
                mockk(),
                mockk(),
                mockk(),
                mockk(),
                mockk(),
                flags,
                mockk(),
                mockk(),
                mockk(relaxed = true),
            )
            val event = MeetingAnalysisChangedEvent(
                "0HZX2K7M9Q4AN",
                Instant.now(),
                MeetingAnalysisFlow(MeetingAnalysisFlowStatus.REVIEWABLE, emptyList()),
            )

            LogCapture(RequestAnalysisReadyNotificationOnReviewable::class).use { capture ->
                listener.on(event)

                val lines = capture.lines("검토 결과 준비 알림 요청 실패", Level.ERROR)
                lines shouldHaveSize 1
                lines.single() shouldContain "exception=IllegalStateException"
            }
        }
    })
