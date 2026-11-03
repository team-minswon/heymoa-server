package com.heymoa.analysis.application

import com.heymoa.note.application.NoteRepository
import com.heymoa.proposal.application.ApplyTranscriptAnalysisRunService
import com.heymoa.proposal.application.dto.ApplyTranscriptAnalysisRunCommand
import com.heymoa.shared.infra.AnalysisProperties
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.domain.TranscriptSegment
import io.hypersistence.tsid.TSID
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class RecoverUnrequestedMeetingAnalysisHandlerIT(
    private val watch: MeetingAnalysisInputWatchRepository,
    private val input: CheckMeetingAnalysisInputHandler,
    private val autoRequest: RequestMeetingAnalysisHandler,
    private val requests: MeetingAnalysisRequestRepository,
    private val notes: NoteRepository,
    private val segments: TranscriptSegmentRepository,
    private val apply: ApplyTranscriptAnalysisRunService,
    private val fixtures: Fixtures,
    private val analysisProperties: AnalysisProperties,
    private val transactionTemplate: TransactionTemplate,
    private val jdbc: JdbcTemplate,
) : AbstractIntegrationTest() {
    // 테스트 프로필은 자동 요청을 끈다. 그래서 반영 완료 계기가 요청을 만들지 않는 것이 곧 「계기를 잃은」 상태다
    private val sweeper = RecoverUnrequestedMeetingAnalysisHandler(
        watch,
        input,
        autoRequest,
        notes,
        analysisProperties.copy(autoRequest = true),
        transactionTemplate,
    )

    @Test
    fun `반영이 끝났는데 자동 요청 계기를 잃은 회의는 점검이 요청을 한 번만 만든다`() {
        val noteId = endedWithUtterance(Instant.now().minusSeconds(60))
        applyRun(noteId)
        assertThat(requests.findLatestByNoteId(noteId)).isNull()

        assertThat(sweeper.sweep(Instant.now())).isEqualTo(1)
        assertThat(sweeper.sweep(Instant.now())).isZero()

        assertThat(requests.findIdsByNoteId(noteId)).hasSize(1)
    }

    @Test
    fun `점검 둘이 동시에 돌아도 복구 요청은 하나다`() {
        val noteId = endedWithUtterance(Instant.now().minusSeconds(60))
        applyRun(noteId)

        assertThat(concurrently { sweeper.sweep(Instant.now()) }.sum()).isEqualTo(1)
        assertThat(requests.findIdsByNoteId(noteId)).hasSize(1)
    }

    @Test
    fun `자동 요청 유예 안이면 점검이 건드리지 않는다`() {
        val noteId = endedWithUtterance(Instant.now())
        applyRun(noteId)

        assertThat(sweeper.sweep(Instant.now())).isZero()
        assertThat(requests.findLatestByNoteId(noteId)).isNull()
    }

    @Test
    fun `종료 뒤 상한이 지나도 입력이 준비되지 않으면 노트마다 한 번만 알린다`() {
        val noteId = endedWithUtterance(Instant.now().minus(analysisProperties.requestTimeout).minusSeconds(60))

        assertThat(concurrently { sweeper.sweep(Instant.now()) }.sum()).isEqualTo(1)
        assertThat(sweeper.sweep(Instant.now())).isZero()

        assertThat(reportCount(noteId)).isEqualTo(1)
        assertThat(requests.findLatestByNoteId(noteId)).isNull()
    }

    @Test
    fun `상한 전이면 준비 전이어도 알리지 않는다`() {
        val noteId = endedWithUtterance(Instant.now().minus(Duration.ofMinutes(1)))

        assertThat(sweeper.sweep(Instant.now())).isZero()
        assertThat(reportCount(noteId)).isZero()
    }

    @Test
    fun `알린 뒤 입력이 준비되면 점검이 요청을 만든다`() {
        val noteId = endedWithUtterance(Instant.now().minus(analysisProperties.requestTimeout).minusSeconds(60))
        assertThat(sweeper.sweep(Instant.now())).isEqualTo(1)

        applyRun(noteId)

        assertThat(sweeper.sweep(Instant.now())).isEqualTo(1)
        assertThat(requests.findIdsByNoteId(noteId)).hasSize(1)
    }

    private fun endedWithUtterance(endedAt: Instant): String {
        val f = fixtures.memberWithNote()
        f.note.startMeetingBy(f.userId)
        f.note.endMeeting(endedAt)
        notes.save(f.note)
        val session = requireNotNull(fixtures.session(f.noteId).id)
        segments.save(TranscriptSegment.create(session, f.noteId, 1, "발화", 0, 1_000))
        return f.noteId
    }

    private fun applyRun(noteId: String) {
        val runId = TSID.Factory.getTsid().toString()
        apply(ApplyTranscriptAnalysisRunCommand(noteId, runId, 1, 1, emptyList(), emptyList()))
    }

    private fun reportCount(noteId: String): Int = requireNotNull(
        jdbc.queryForObject(
            "SELECT count(*) FROM meeting_analysis_input_overdue_reports WHERE note_id = ?",
            Int::class.java,
            noteId,
        ),
    )

    private fun concurrently(block: () -> Int): List<Int> {
        val barrier = CyclicBarrier(2)
        val executor = Executors.newFixedThreadPool(2)
        try {
            return (1..2).map {
                executor.submit<Int> {
                    barrier.await(5, TimeUnit.SECONDS)
                    block()
                }
            }.map { it.get(15, TimeUnit.SECONDS) }
        } finally {
            executor.shutdownNow()
        }
    }
}
