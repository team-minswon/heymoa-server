package com.heymoa.analysis.application

import com.heymoa.analysis.application.exception.AnalysisInProgressException
import com.heymoa.analysis.application.exception.MeetingNotEndedException
import com.heymoa.analysis.domain.AnalysisJobStatus
import com.heymoa.analysis.infra.persistence.AnalysisJobJpaRepository
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class RequestAnalysisServiceIT(
    private val service: RequestAnalysisService,
    private val endMeetingService: EndMeetingService,
    private val analysisJobJpaRepository: AnalysisJobJpaRepository,
    private val noteJpaRepository: NoteJpaRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `종료된 회의에서 진행 중 잡이 없으면 새 잡을 생성한다`() {
        val fixture = saveFixture()
        startAndPause(fixture)
        val first = endMeetingService(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id))
        // FAILED 전이는 APP-72에서 추가되므로, 여기서는 잡을 삭제해 '진행 중 잡 없음' 상태를 만든다
        analysisJobJpaRepository.deleteById(first.analysisId)

        val result = service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id))

        assertThat(result.status).isEqualTo(AnalysisJobStatus.PENDING)
        assertThat(result.analysisId).isNotEqualTo(first.analysisId)
    }

    @Test
    fun `회의가 종료되지 않았으면 거부한다`() {
        val fixture = saveFixture()

        assertThatThrownBy { service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id)) }
            .isInstanceOf(MeetingNotEndedException::class.java)
    }

    @Test
    fun `진행 중인 잡이 있으면 거부한다`() {
        val fixture = saveFixture()
        startAndPause(fixture)
        endMeetingService(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id))

        assertThatThrownBy { service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id)) }
            .isInstanceOf(AnalysisInProgressException::class.java)
    }

    private fun saveFixture() = fixtures.memberWithNote()

    private fun startAndPause(fixture: MemberWithNote) {
        fixture.note.startMeetingBy(requireNotNull(fixture.user.id))
        fixture.note.pauseMeeting()
        noteJpaRepository.saveAndFlush(fixture.note)
    }
}
