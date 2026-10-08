package com.heymoa.transcription.application

import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.TranscriptGapStore
import com.heymoa.transcription.domain.TranscriptGap
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate

class TranscriptGapRecorderIT(
    private val repository: TranscriptGapRepository,
    private val gapJpaRepository: TranscriptGapStore,
    private val fixtures: Fixtures,
    private val transactionManager: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    /**
     * codex 적대적 리뷰 2차 P2. INSERT 가 롤백되면 엔티티는 TSID 만 받고 행은 없다. 같은 엔티티로 다시 쓰면 merge 가
     * 없는 행을 찾아 실패해 그 공백도, 뒤의 공백도 영영 못 쓴다.
     */
    @Test
    fun `커밋이 롤백된 공백은 다음 쓰기에서 행으로 남는다`() {
        val sessionId = requireNotNull(fixtures.session(requireNotNull(fixtures.noteOnly().id)).id)
        var rollbacks = 1
        val flaky = object : TranscriptGapRepository by repository {
            override fun save(gap: TranscriptGap): TranscriptGap {
                if (rollbacks-- <= 0) return repository.save(gap)
                return requireNotNull(
                    TransactionTemplate(transactionManager).execute {
                        repository.save(gap)
                        throw IllegalStateException("커밋 직전 연결이 끊겼다")
                    },
                )
            }
        }
        val recorder = TranscriptGapRecorder(sessionId, 1, flaky)

        recorder.add(TranscriptGap.Kind.TRIM, 0, 1_000)
        recorder.flush()
        recorder.add(TranscriptGap.Kind.NOT_SENT, 2_000, 3_000)
        recorder.flush()

        assertThat(recorder.hasUnsaved()).isFalse()
        assertThat(
            gapJpaRepository.findAll().filter { it.transcriptionSessionId == sessionId }.map {
                it.kind to
                    (it.startedAtMs to it.endedAtMs)
            },
        )
            .containsExactlyInAnyOrder(
                TranscriptGap.Kind.TRIM to (0L to 1_000L),
                TranscriptGap.Kind.NOT_SENT to (2_000L to 3_000L),
            )
    }

    @Test
    fun `맞닿는 구간을 두 번에 나눠 써도 같은 종류의 행 하나가 늘어난다`() {
        val sessionId = requireNotNull(fixtures.session(requireNotNull(fixtures.noteOnly().id)).id)
        val recorder = TranscriptGapRecorder(sessionId, 1, repository)

        recorder.add(TranscriptGap.Kind.TRIM, 0, 1_000)
        recorder.flush()
        recorder.add(TranscriptGap.Kind.TRIM, 1_000, 2_000)
        recorder.flush()

        assertThat(
            gapJpaRepository.findAll()
                .filter { it.transcriptionSessionId == sessionId && it.kind == TranscriptGap.Kind.TRIM }
                .map { it.startedAtMs to it.endedAtMs },
        ).containsExactly(0L to 2_000L)
    }
}
