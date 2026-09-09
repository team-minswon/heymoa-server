package com.heymoa.analysis.application

import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.analysis.domain.MeetingRelationsReadiness
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class ReadMeetingRelationsReadinessHandlerIT(
    private val readiness: ReadMeetingRelationsReadinessHandler,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `지금 검토본 판으로 RELATIONS 가 성공한 최신 요청만 승인 근거가 됩니다`() {
        val f = fixtures.memberWithNote()
        assertThat(readiness(f.noteId, 1)).isEqualTo(MeetingRelationsReadiness.ANALYSIS_MISSING)

        fixtures.meetingAnalysis(f.note, f.userId, reviewRevision = 1, relations = MeetingRegionStatus.FAILED)
        assertThat(readiness(f.noteId, 1)).isEqualTo(MeetingRelationsReadiness.RELATIONS_NOT_SUCCEEDED)

        fixtures.meetingAnalysis(f.note, f.userId, reviewRevision = 1)
        assertThat(readiness(f.noteId, 1)).isEqualTo(MeetingRelationsReadiness.READY)
        assertThat(readiness(f.noteId, 2)).isEqualTo(MeetingRelationsReadiness.REVIEW_STALE)

        fixtures.meetingAnalysis(f.note, f.userId, reviewRevision = 2, callback = false)
        assertThat(readiness(f.noteId, 2)).isEqualTo(MeetingRelationsReadiness.ANALYSIS_PENDING)
    }
}
