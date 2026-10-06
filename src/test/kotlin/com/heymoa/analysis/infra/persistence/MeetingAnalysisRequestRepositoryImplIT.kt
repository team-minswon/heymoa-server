package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.application.MeetingAnalysisRequestRepository
import com.heymoa.analysis.domain.MeetingAnalysisRegion
import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.analysis.domain.MeetingAnalysisSchema
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import io.hypersistence.tsid.TSID
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class MeetingAnalysisRequestRepositoryImplIT(
    private val requests: MeetingAnalysisRequestRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `영역을 요청한 최신 요청은 그 영역을 요청하지 않은 더 새 요청을 건너뛴다`() {
        val f = fixtures.memberWithNote()
        val older = requests.save(request(f.noteId, f.userId, MeetingAnalysisSchema.LEGACY_REGIONS))
        val newer = requests.save(request(f.noteId, f.userId, listOf(MeetingAnalysisRegion.EVALUATION)))

        assertThat(requests.findLatestByNoteId(f.noteId)?.id).isEqualTo(newer.id)
        assertThat(requests.findLatestByNoteIdRequesting(f.noteId, MeetingAnalysisRegion.SUMMARY)?.id)
            .isEqualTo(older.id)
        assertThat(requests.findLatestByNoteIdRequesting(f.noteId, MeetingAnalysisRegion.EVALUATION)?.id)
            .isEqualTo(newer.id)
    }

    @Test
    fun `그 영역을 요청한 적이 없으면 없다`() {
        val f = fixtures.memberWithNote()
        requests.save(request(f.noteId, f.userId, listOf(MeetingAnalysisRegion.RELATIONS)))

        assertThat(requests.findLatestByNoteIdRequesting(f.noteId, MeetingAnalysisRegion.SUMMARY)).isNull()
    }

    private fun request(noteId: String, userId: String, regions: List<MeetingAnalysisRegion>) =
        MeetingAnalysisRequest.create(TSID.Factory.getTsid().toString(), noteId, userId, "{}", regions)
}
