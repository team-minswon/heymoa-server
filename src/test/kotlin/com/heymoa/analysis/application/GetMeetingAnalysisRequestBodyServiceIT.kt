package com.heymoa.analysis.application

import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.analysis.domain.MeetingAnalysisStage
import com.heymoa.shared.domain.MeetingAnalysisRegion
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import io.hypersistence.tsid.TSID
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class GetMeetingAnalysisRequestBodyServiceIT(
    private val fixtures: Fixtures,
    private val requests: MeetingAnalysisRequestRepository,
    private val capture: CaptureMeetingAnalysisRequestHandler,
    private val bodies: GetMeetingAnalysisRequestBodyService,
) : AbstractIntegrationTest() {
    @Test
    fun `배포 전 구형 A 가 대기 중이어도 새 B 가 요약 본문을 폐기하지 않는다`() {
        fun id() = TSID.Factory.getTsid().toString()
        val f = fixtures.memberWithNote()
        val a = id()
        val b = id()
        val body = """{"requestedRegions":["SUMMARY","RELATIONS"]}"""
        requests.save(
            MeetingAnalysisRequest.create(
                a,
                f.noteId,
                f.userId,
                body,
                listOf(MeetingAnalysisRegion.SUMMARY, MeetingAnalysisRegion.RELATIONS),
            ),
        )
        assertThat(capture.automatic(f.userId, f.noteId, b, MeetingAnalysisStage.ITEM_ENRICHMENT)).isTrue()

        assertThat(bodies(a)).isEqualTo(body)
        assertThat(requests.findLatestPrimaryByNoteId(f.noteId)?.id).isEqualTo(a)
        assertThat(requests.findLatestByNoteIdRequesting(f.noteId, MeetingAnalysisRegion.RELATIONS)?.id).isEqualTo(b)
    }
}
