package com.heymoa.analysis.application

import com.heymoa.analysis.domain.MeetingAnalysisFlowStatus
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.analysis.domain.MeetingReview
import com.heymoa.diarization.application.DiarizationJobRepository
import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.note.application.NoteRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant

class ReadMeetingAnalysisFlowHandlerIT(
    private val flow: ReadMeetingAnalysisFlowHandler,
    private val notes: NoteRepository,
    private val reviews: MeetingReviewRepository,
    private val diarizations: DiarizationJobRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `회의가 끝나기 전과 화자 분리가 도는 동안은 화자 분리 중이다`() {
        val f = fixtures.memberWithNote()
        assertThat(flow(f.noteId)).isEqualTo(MeetingAnalysisFlowStatus.DIARIZING)

        end(f)
        diarizations.save(DiarizationJob.create(f.noteId))

        assertThat(flow(f.noteId)).isEqualTo(MeetingAnalysisFlowStatus.DIARIZING)
    }

    @Test
    fun `화자 분리 잡 없이 끝난 회의는 요청 전이고 요청 행이 생기면 분석 중이다`() {
        val f = end(fixtures.memberWithNote())
        assertThat(flow(f.noteId)).isEqualTo(MeetingAnalysisFlowStatus.NOT_REQUESTED)

        fixtures.meetingAnalysis(f.note, f.userId, callback = false)

        assertThat(flow(f.noteId)).isEqualTo(MeetingAnalysisFlowStatus.ANALYZING)
    }

    @Test
    fun `최신 요청의 RELATIONS 가 실패면 분석 실패이고 성공이면 검토 가능이며 확정되면 확정됨이다`() {
        val f = end(fixtures.memberWithNote())
        fixtures.meetingAnalysis(f.note, f.userId, relations = MeetingRegionStatus.FAILED)
        assertThat(flow(f.noteId)).isEqualTo(MeetingAnalysisFlowStatus.ANALYSIS_FAILED)

        fixtures.meetingAnalysis(f.note, f.userId)
        assertThat(flow(f.noteId)).isEqualTo(MeetingAnalysisFlowStatus.REVIEWABLE)

        val approval = fixtures.meetingApproval(f)
        reviews.save(MeetingReview.create(f.noteId, emptyList()).apply { approve(approval.id) })
        assertThat(flow(f.noteId)).isEqualTo(MeetingAnalysisFlowStatus.CONFIRMED)
    }

    @Test
    fun `화자 분리가 실패한 노트는 분석 실패다`() {
        val f = end(fixtures.memberWithNote())

        diarizations.save(DiarizationJob.create(f.noteId).apply { awaitReview(DiarizationOutcome.FAILED, "업체 실패") })

        assertThat(flow(f.noteId)).isEqualTo(MeetingAnalysisFlowStatus.ANALYSIS_FAILED)
    }

    private fun end(f: MemberWithNote): MemberWithNote {
        f.note.startMeetingBy(f.userId)
        f.note.endMeetingBy(f.userId, Instant.now())
        notes.save(f.note)
        return f
    }
}
