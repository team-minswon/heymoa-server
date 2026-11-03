package com.heymoa.proposal.presentation.scheduler

import ch.qos.logback.classic.Level
import com.heymoa.proposal.application.RejectAbandonedTranscriptAnalysisRunsService
import com.heymoa.shared.infra.AnalysisProperties
import com.heymoa.support.log.LogCapture
import io.mockk.every
import io.mockk.mockk
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.net.URI
import java.time.Clock
import java.time.Duration
import java.time.Instant

class TranscriptAnalysisRunWatchdogSchedulerTest {
    @Test
    fun `연속 실패 시한에 한 번 알리고 성공 뒤 새 실패를 다시 감지한다`() {
        val reject = mockk<RejectAbandonedTranscriptAnalysisRunsService>()
        val clock = mockk<Clock>()
        var now = Instant.EPOCH
        every { clock.instant() } answers { now }
        every { reject() } throws IllegalStateException("private payload")
        val properties = AnalysisProperties(
            ai = AnalysisProperties.AiProperties(URI.create("http://ai"), URI.create("http://server")),
            runWatchdogFailureAlertAfter = Duration.ofMinutes(5),
        )
        val scheduler = TranscriptAnalysisRunWatchdogScheduler(reject, clock, properties)
        LogCapture(TranscriptAnalysisRunWatchdogScheduler::class).use { logs ->
            scheduler.run()
            now = Instant.EPOCH.plusSeconds(299)
            scheduler.run()
            assertThat(logs.lines("버려진 전사 분석 run 정리 장기 실패", Level.ERROR)).isEmpty()
            assertThat(logs.lines("버려진 전사 분석 run 정리 실패", Level.WARN)).hasSize(1)

            every { reject() } throws IllegalArgumentException("private payload")
            now = Instant.EPOCH.plusSeconds(300)
            scheduler.run()
            now = Instant.EPOCH.plusSeconds(600)
            scheduler.run()
            assertThat(logs.lines("버려진 전사 분석 run 정리 장기 실패", Level.ERROR))
                .containsExactly(
                    "버려진 전사 분석 run 정리 장기 실패: exception=IllegalArgumentException, elapsedSeconds=300",
                )

            every { reject() } returns 0
            scheduler.run()
            every { reject() } throws IllegalStateException("private payload")
            scheduler.run()
            now = Instant.EPOCH.plusSeconds(900)
            scheduler.run()
            assertThat(logs.lines("버려진 전사 분석 run 정리 장기 실패", Level.ERROR)).hasSize(2)
        }
    }
}
