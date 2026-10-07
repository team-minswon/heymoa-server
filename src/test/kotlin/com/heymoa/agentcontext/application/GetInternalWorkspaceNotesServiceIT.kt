package com.heymoa.agentcontext.application

import com.heymoa.analysis.infra.persistence.AnalysisJobEntity
import com.heymoa.analysis.infra.persistence.AnalysisJobJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class GetInternalWorkspaceNotesServiceIT(
    private val service: GetInternalWorkspaceNotesService,
    private val analysisJobJpaRepository: AnalysisJobJpaRepository,
    private val fixtures: Fixtures,
    private val reviews: com.heymoa.analysis.application.MeetingReviewRepository,
) : AbstractIntegrationTest() {

    @Test
    fun `워크스페이스의 노트를 분석 존재 여부와 함께 반환하고 다른 워크스페이스는 제외한다`() {
        val fixture = fixtures.memberWithNote()
        val other = fixtures.memberWithNote()
        val job = AnalysisJobEntity.create(fixture.noteId)
        job.markSucceeded()
        analysisJobJpaRepository.saveAndFlush(job)

        val notes = service(fixture.workspaceId)

        assertThat(notes).hasSize(1)
        assertThat(notes[0].noteId).isEqualTo(fixture.noteId)
        assertThat(notes[0].hasAnalysis).isTrue()
        assertThat(notes.map { it.noteId }).doesNotContain(other.noteId)
    }

    @Test
    fun `검토본이 있는 새 흐름 노트도 hasAnalysis가 true다`() {
        val fixture = fixtures.memberWithNote()
        reviews.save(com.heymoa.analysis.domain.MeetingReview.create(fixture.noteId, emptyList()))

        assertThat(service(fixture.workspaceId).single().hasAnalysis).isTrue()
    }

    @Test
    fun `성공한 분석이 없으면 hasAnalysis가 false다`() {
        val fixture = fixtures.memberWithNote()
        analysisJobJpaRepository.saveAndFlush(AnalysisJobEntity.create(fixture.noteId))

        val notes = service(fixture.workspaceId)

        assertThat(notes).hasSize(1)
        assertThat(notes[0].hasAnalysis).isFalse()
    }
}
