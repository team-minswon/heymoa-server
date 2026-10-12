package com.heymoa.analysis.application

import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.analysis.domain.MeetingReview
import com.heymoa.diarization.application.DiarizationJobRepository
import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.note.application.NoteRepository
import com.heymoa.shared.domain.MeetingAnalysisFlowStatus
import com.heymoa.shared.domain.MeetingAnalysisRegion
import com.heymoa.shared.domain.MeetingAnalysisRegionState
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import io.hypersistence.tsid.TSID
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant

class ReadMeetingAnalysisFlowHandlerIT(
    private val flow: ReadMeetingAnalysisFlowHandler,
    private val notes: NoteRepository,
    private val reviews: MeetingReviewRepository,
    private val diarizations: DiarizationJobRepository,
    private val fixtures: Fixtures,
    private val requests: MeetingAnalysisRequestRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `판 2 요청 A 의 영역 진행에는 담당 영역이 붙고 화자 분리가 없으면 건너뜀이며 옛 요청에는 붙지 않는다`() {
        val f = end(fixtures.memberWithNote())
        requests.save(
            MeetingAnalysisRequest.create(
                TSID.Factory.getTsid().toString(),
                f.noteId,
                f.userId,
                "{}",
                listOf(MeetingAnalysisRegion.SUMMARY, MeetingAnalysisRegion.RELATIONS),
            ),
        )

        assertThat(flow.flow(f.noteId).regions.map { it.region to it.state }).containsExactly(
            MeetingAnalysisRegion.SUMMARY to MeetingAnalysisRegionState.PENDING,
            MeetingAnalysisRegion.RELATIONS to MeetingAnalysisRegionState.PENDING,
            MeetingAnalysisRegion.ITEM_ENRICHMENT to MeetingAnalysisRegionState.SKIPPED,
        )

        val legacy = end(fixtures.memberWithNote())
        fixtures.meetingAnalysis(legacy.note, legacy.userId, callback = false)
        assertThat(
            flow.flow(legacy.noteId).regions.map {
                it.region
            },
        ).doesNotContain(MeetingAnalysisRegion.ITEM_ENRICHMENT)
    }

    @Test
    fun `회의가 끝나기 전은 분석 전이고 끝나면 화자 분리가 도는 중이어도 요청 전이다`() {
        val f = fixtures.memberWithNote()
        assertThat(flow(f.noteId)).isEqualTo(MeetingAnalysisFlowStatus.DIARIZING)

        end(f)
        diarizations.save(DiarizationJob.create(f.noteId))

        assertThat(flow(f.noteId)).isEqualTo(MeetingAnalysisFlowStatus.NOT_REQUESTED)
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
    fun `화자 분리가 실패해도 요약은 기다리지 않아 요청 전이다`() {
        val f = end(fixtures.memberWithNote())

        diarizations.save(DiarizationJob.create(f.noteId).apply { awaitReview(DiarizationOutcome.FAILED, "업체 실패") })

        assertThat(flow(f.noteId)).isEqualTo(MeetingAnalysisFlowStatus.NOT_REQUESTED)
    }

    private fun end(f: MemberWithNote): MemberWithNote {
        f.note.startMeetingBy(f.userId)
        f.note.endMeeting(Instant.now())
        notes.save(f.note)
        return f
    }
}
