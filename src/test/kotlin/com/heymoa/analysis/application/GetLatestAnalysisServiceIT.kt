package com.heymoa.analysis.application

import com.heymoa.analysis.application.exception.AnalysisJobNotFoundException
import com.heymoa.analysis.domain.AnalysisJob
import com.heymoa.analysis.domain.AnalysisJobStatus
import com.heymoa.analysis.infra.persistence.AnalysisJobJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.user.domain.User
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class GetLatestAnalysisServiceIT(
    private val service: GetLatestAnalysisService,
    private val analysisJobJpaRepository: AnalysisJobJpaRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `PENDING 잡은 결과 필드가 null이다`() {
        val f = saveFixture()
        analysisJobJpaRepository.saveAndFlush(AnalysisJob.create(requireNotNull(f.note.id)))

        val view = service(requireNotNull(f.user.id), requireNotNull(f.note.id))

        assertThat(view.status).isEqualTo(AnalysisJobStatus.PENDING)
        assertThat(view.overview).isNull()
    }

    @Test
    fun `SUCCEEDED 잡은 markdown 결과를 반환한다`() {
        val f = saveFixture()
        val job = AnalysisJob.create(requireNotNull(f.note.id))
        job.markSucceeded("# 개요", "- 액션", "- 인사이트")
        analysisJobJpaRepository.saveAndFlush(job)

        val view = service(requireNotNull(f.user.id), requireNotNull(f.note.id))

        assertThat(view.status).isEqualTo(AnalysisJobStatus.SUCCEEDED)
        assertThat(view.overview).isEqualTo("# 개요")
        assertThat(view.actionItems).isEqualTo("- 액션")
    }

    @Test
    fun `분석 이력이 없으면 예외를 던진다`() {
        val f = saveFixture()

        assertThatThrownBy { service(requireNotNull(f.user.id), requireNotNull(f.note.id)) }
            .isInstanceOf(AnalysisJobNotFoundException::class.java)
    }

    @Test
    fun `타 워크스페이스 멤버는 접근이 거부된다`() {
        val f = saveFixture()
        analysisJobJpaRepository.saveAndFlush(AnalysisJob.create(requireNotNull(f.note.id)))
        val outsider = saveOutsiderUser()

        assertThatThrownBy { service(requireNotNull(outsider.id), requireNotNull(f.note.id)) }
            .isInstanceOf(WorkspaceNotFoundException::class.java)
    }

    private fun saveFixture() = fixtures.memberWithNote()

    /** 멤버가 아닌 유저 — 다른 워크스페이스에 만들고 멤버십을 붙이지 않는다. */
    private fun saveOutsiderUser(): User = fixtures.user(fixtures.workspace("타 워크스페이스"), "외부인")
}
