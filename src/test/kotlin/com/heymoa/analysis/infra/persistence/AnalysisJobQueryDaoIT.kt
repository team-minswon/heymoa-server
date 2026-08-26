package com.heymoa.analysis.infra.persistence

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.heymoa.analysis.application.AnalysisJobQueryDao
import com.heymoa.analysis.domain.AnalysisJob
import com.heymoa.analysis.domain.AnalysisJobStatus
import com.heymoa.analysis.domain.MeetingItem
import com.heymoa.analysis.domain.MeetingItemEvidence
import com.heymoa.analysis.domain.MeetingItemKind
import com.heymoa.analysis.domain.MeetingItemSourceCandidate
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.infra.persistence.TranscriptSegmentJpaRepository
import com.heymoa.transcription.infra.persistence.TranscriptionSessionJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant

class AnalysisJobQueryDaoIT(
    private val queryDao: AnalysisJobQueryDao,
    private val analysisJobJpaRepository: AnalysisJobJpaRepository,
    private val meetingItemJpaRepository: MeetingItemJpaRepository,
    private val meetingItemEvidenceJpaRepository: MeetingItemEvidenceJpaRepository,
    private val meetingItemSourceCandidateJpaRepository: MeetingItemSourceCandidateJpaRepository,
    private val transcriptionSessionJpaRepository: TranscriptionSessionJpaRepository,
    private val transcriptSegmentJpaRepository: TranscriptSegmentJpaRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `가장 최근 잡 결과를 반환한다`() {
        val noteId = requireNotNull(fixtures.noteOnly().id)
        analysisJobJpaRepository.saveAndFlush(AnalysisJob.create(noteId))
        val newer = analysisJobJpaRepository.saveAndFlush(AnalysisJob.create(noteId))

        val latest = queryDao.findLatestResultByNoteId(noteId)

        assertThat(latest?.analysisId).isEqualTo(newer.id)
        assertThat(latest?.status).isEqualTo(AnalysisJobStatus.PENDING)
    }

    @Test
    fun `잡이 없으면 null을 반환한다`() {
        val noteId = requireNotNull(fixtures.noteOnly().id)

        assertThat(queryDao.findLatestResultByNoteId(noteId)).isNull()
    }

    /**
     * 근거의 문장·시각은 저장된 사본이 아니라 `transcript_segments` join 결과다.
     * 근거 0개 항목이 left join에서 살아남는지도 함께 본다 — inner join이면 조용히 사라진다.
     */
    @Test
    fun `항목에 근거 문장과 시작 시각을 join으로 채우고 근거 없는 항목도 남긴다`() {
        val noteId = requireNotNull(fixtures.noteOnly().id)
        val job = AnalysisJob.create(noteId).apply { markSucceeded() }
        analysisJobJpaRepository.saveAndFlush(job)
        val analysisId = requireNotNull(job.id)
        val segmentId = saveSegment(noteId)
        val withEvidence = meetingItemJpaRepository.saveAndFlush(
            MeetingItem.create(analysisId, noteId, MeetingItemKind.OVERVIEW, 0, "근거 있는 항목"),
        )
        meetingItemJpaRepository.saveAndFlush(
            MeetingItem.create(analysisId, noteId, MeetingItemKind.OVERVIEW, 1, "근거 없는 항목"),
        )
        meetingItemEvidenceJpaRepository.saveAndFlush(
            MeetingItemEvidence.create(requireNotNull(withEvidence.id), segmentId, 0),
        )
        meetingItemSourceCandidateJpaRepository.saveAndFlush(
            MeetingItemSourceCandidate.create(requireNotNull(withEvidence.id), "0K9GVJT2C4Q2B", 9, 0),
        )

        val view = queryDao.findLatestResultByNoteId(noteId)

        val overview = requireNotNull(view).sections.single { it.kind == MeetingItemKind.OVERVIEW }
        assertThat(overview.items.map { it.content }).containsExactly("근거 있는 항목", "근거 없는 항목")
        assertThat(overview.items[0].evidence.single().text).isEqualTo("그럼 결제 쪽부터 보죠")
        assertThat(overview.items[0].evidence.single().startedAtMs).isEqualTo(252_000)
        assertThat(overview.items[1].evidence).isEmpty()
        assertThat(jacksonObjectMapper().writeValueAsString(overview.items[0]))
            .contains("\"sourceCandidates\":[{\"candidateId\":\"0K9GVJT2C4Q2B\",\"revision\":9}]")
    }

    private fun saveSegment(noteId: String): String {
        val session = transcriptionSessionJpaRepository.saveAndFlush(
            TranscriptionSession.create(noteId, Instant.parse("2026-08-01T00:00:00Z")),
        )
        return requireNotNull(
            transcriptSegmentJpaRepository.saveAndFlush(
                TranscriptSegment.create(
                    requireNotNull(session.id),
                    session.noteId,
                    1,
                    "그럼 결제 쪽부터 보죠",
                    252_000,
                    254_000,
                ),
            ).id,
        )
    }
}
