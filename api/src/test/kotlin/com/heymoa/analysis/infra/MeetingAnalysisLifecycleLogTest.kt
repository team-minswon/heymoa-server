package com.heymoa.analysis.infra

import ch.qos.logback.classic.Level
import com.heymoa.support.log.LogCapture
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.time.Clock

class MeetingAnalysisLifecycleLogTest {
    @Test
    fun `요청 만료는 커밋 뒤 ERROR로 기록한다`() {
        LogCapture(MeetingAnalysisLifecycleLog::class).use { logs ->
            TransactionSynchronizationManager.initSynchronization()
            try {
                MeetingAnalysisLifecycleLog(Clock.systemUTC()).expired(2)
                assertThat(logs.lines("회의 분석 요청 만료 기록 완료")).isEmpty()
                TransactionSynchronizationManager.getSynchronizations().forEach { it.afterCommit() }
                assertThat(logs.lines("회의 분석 요청 만료 기록 완료", Level.ERROR))
                    .containsExactly("회의 분석 요청 만료 기록 완료: count=2")
            } finally {
                TransactionSynchronizationManager.clearSynchronization()
            }
        }
    }
}
