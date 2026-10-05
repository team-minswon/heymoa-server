package com.heymoa.analysis.application

import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.analysis.infra.ai.AnalysisProperties
import com.heymoa.project.application.ProjectAnalysisRequestRepository
import com.heymoa.project.domain.ProjectAnalysisPurpose
import com.heymoa.project.domain.ProjectAnalysisRequest
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import io.hypersistence.tsid.TSID
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class RecordExpiredAnalysisRequestsHandlerIT(
    private val handler: RecordExpiredAnalysisRequestsHandler,
    private val meetings: MeetingAnalysisRequestRepository,
    private val projects: ProjectAnalysisRequestRepository,
    private val properties: AnalysisProperties,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `한도를 넘겼는데 콜백이 없는 요청에만 만료 시각을 한 번 적는다`() {
        val f = fixtures.memberWithNote()
        val meeting = meetings.save(
            MeetingAnalysisRequest.create(TSID.Factory.getTsid().toString(), f.noteId, f.userId, "{}"),
        )
        val project = projects.save(
            ProjectAnalysisRequest.create(
                TSID.Factory.getTsid().toString(),
                f.projectId,
                f.userId,
                ProjectAnalysisPurpose.CONCEPT_SUMMARY,
                1,
                0,
                "{}",
            ),
        )
        val answered = meetings.save(
            MeetingAnalysisRequest.create(TSID.Factory.getTsid().toString(), f.noteId, f.userId, "{}")
                .apply { storeCallback("{}") },
        )
        val deadline = meeting.createdAt.plus(properties.requestTimeout)

        // 상한과 정확히 같은 시각은 아직 분석 중이다 — expired() 와 같은 경계
        assertThat(handler.record(deadline)).isZero()

        val first = deadline.plusSeconds(1)
        assertThat(handler.record(first)).isEqualTo(2)
        assertThat(meetings.findById(meeting.id)?.expiredAt).isEqualTo(first)
        assertThat(projects.findById(project.id)?.expiredAt).isEqualTo(first)
        assertThat(meetings.findById(answered.id)?.expiredAt).isNull()

        // 스케줄러가 다시 돌아도(다른 인스턴스여도) 값은 처음 것 그대로다
        assertThat(handler.record(first.plusSeconds(60))).isZero()
        assertThat(meetings.findById(meeting.id)?.expiredAt).isEqualTo(first)
        assertThat(projects.findById(project.id)?.expiredAt).isEqualTo(first)
    }
}
