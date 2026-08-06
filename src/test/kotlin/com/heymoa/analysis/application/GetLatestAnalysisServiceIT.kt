package com.heymoa.analysis.application

import com.heymoa.analysis.application.exception.AnalysisJobNotFoundException
import com.heymoa.analysis.domain.AnalysisJob
import com.heymoa.analysis.domain.AnalysisJobStatus
import com.heymoa.analysis.domain.MeetingItem
import com.heymoa.analysis.domain.MeetingItemKind
import com.heymoa.analysis.infra.persistence.AnalysisJobJpaRepository
import com.heymoa.analysis.infra.persistence.MeetingItemJpaRepository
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
    private val meetingItemJpaRepository: MeetingItemJpaRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `PENDING 잡은 섹션이 비어 있다`() {
        val f = saveFixture()
        analysisJobJpaRepository.saveAndFlush(AnalysisJob.create(requireNotNull(f.note.id)))

        val view = service(requireNotNull(f.user.id), requireNotNull(f.note.id))

        assertThat(view.status).isEqualTo(AnalysisJobStatus.PENDING)
        assertThat(view.sections).isEmpty()
    }

    @Test
    fun `SUCCEEDED 잡은 항목을 고정된 섹션 순서로 반환한다`() {
        val f = saveFixture()
        val job = AnalysisJob.create(requireNotNull(f.note.id))
        job.markSucceeded()
        analysisJobJpaRepository.saveAndFlush(job)
        meetingItemJpaRepository.saveAllAndFlush(
            listOf(
                // 저장 순서를 kind 순서와 반대로 둔다 — 서버가 순서를 세우는지 보기 위해서다.
                MeetingItem.create(requireNotNull(job.id), f.noteId, MeetingItemKind.DECISION, 0, "결정"),
                MeetingItem.create(requireNotNull(job.id), f.noteId, MeetingItemKind.OVERVIEW, 0, "개요"),
            ),
        )

        val view = service(requireNotNull(f.user.id), requireNotNull(f.note.id))

        assertThat(view.status).isEqualTo(AnalysisJobStatus.SUCCEEDED)
        assertThat(view.sections.map { it.kind })
            .containsExactly(MeetingItemKind.OVERVIEW, MeetingItemKind.ACTION_ITEM, MeetingItemKind.DECISION)
        assertThat(view.sections.map { section -> section.items.map { it.content } })
            .containsExactly(listOf("개요"), emptyList(), listOf("결정"))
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
