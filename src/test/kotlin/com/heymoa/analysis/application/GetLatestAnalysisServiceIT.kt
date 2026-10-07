package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.AnalysisResultView
import com.heymoa.analysis.application.exception.AnalysisJobNotFoundException
import com.heymoa.analysis.domain.AnalysisJobStatus
import com.heymoa.analysis.domain.MeetingItemKind
import com.heymoa.analysis.infra.persistence.AnalysisJobEntity
import com.heymoa.analysis.infra.persistence.AnalysisJobJpaRepository
import com.heymoa.analysis.infra.persistence.MeetingItemEntity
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
    private val noteAccessHandler: com.heymoa.note.application.NoteAccessHandler,
) : AbstractIntegrationTest() {
    @Test
    fun `PENDING 잡은 섹션이 비어 있다`() {
        val f = fixtures.memberWithNote()
        analysisJobJpaRepository.saveAndFlush(AnalysisJobEntity.create(requireNotNull(f.note.id)))

        val view = service(requireNotNull(f.user.id), requireNotNull(f.note.id))

        assertThat(view.status).isEqualTo(AnalysisJobStatus.PENDING)
        assertThat(view.analysisRunning).isTrue()
        assertThat(view.sections).isEmpty()
    }

    @Test
    fun `SUCCEEDED 잡은 항목을 고정된 섹션 순서로 반환한다`() {
        val f = fixtures.memberWithNote()
        val job = AnalysisJobEntity.create(requireNotNull(f.note.id))
        job.markSucceeded()
        analysisJobJpaRepository.saveAndFlush(job)
        meetingItemJpaRepository.saveAllAndFlush(
            listOf(
                // 저장 순서를 kind 순서와 반대로 둔다 — 서버가 순서를 세우는지 보기 위해서다.
                MeetingItemEntity.create(requireNotNull(job.id), f.noteId, MeetingItemKind.DECISION, 0, "결정"),
                MeetingItemEntity.create(requireNotNull(job.id), f.noteId, MeetingItemKind.OVERVIEW, 0, "개요"),
            ),
        )

        val view = service(requireNotNull(f.user.id), requireNotNull(f.note.id))

        assertThat(view.status).isEqualTo(AnalysisJobStatus.SUCCEEDED)
        assertThat(view.analysisRunning).isFalse()
        assertThat(view.sections.map { it.kind })
            .containsExactly(MeetingItemKind.OVERVIEW, MeetingItemKind.ACTION_ITEM, MeetingItemKind.DECISION)
        assertThat(view.sections.map { section -> section.items.map { it.content } })
            .containsExactly(listOf("개요"), emptyList(), listOf("결정"))
    }

    /**
     * **재요약이 도는 동안 화면이 비면 안 된다.** 요약은 마지막 성공본 그대로 보이고
     * 진행 중이라는 사실만 [AnalysisResultView.retry]로 온다 (APP-421).
     */
    @Test
    fun `재요약이 도는 중에는 마지막 성공본에 진행 상태를 얹어 준다`() {
        val f = fixtures.memberWithNote()
        val succeeded = saveSucceededJob(f.noteId, "개요")
        val running = AnalysisJobEntity.create(f.noteId)
        running.markRunning()
        analysisJobJpaRepository.saveAndFlush(running)

        val view = service(requireNotNull(f.user.id), f.noteId)

        assertThat(view.analysisId).isEqualTo(succeeded.id)
        assertThat(view.status).isEqualTo(AnalysisJobStatus.SUCCEEDED)
        assertThat(view.sections.flatMap { it.items }.map { it.content }).containsExactly("개요")
        assertThat(view.retry?.analysisId).isEqualTo(running.id)
        assertThat(view.retry?.status).isEqualTo(AnalysisJobStatus.RUNNING)
        assertThat(view.analysisRunning).isTrue()
    }

    @Test
    fun `재요약이 실패해도 마지막 성공본이 그대로 보인다`() {
        val f = fixtures.memberWithNote()
        val succeeded = saveSucceededJob(f.noteId, "개요")
        val failed = AnalysisJobEntity.create(f.noteId)
        failed.markFailed("ANALYSIS_TIMEOUT", "분석이 제한 시간을 초과했습니다.")
        analysisJobJpaRepository.saveAndFlush(failed)

        val view = service(requireNotNull(f.user.id), f.noteId)

        assertThat(view.analysisId).isEqualTo(succeeded.id)
        assertThat(view.sections.flatMap { it.items }.map { it.content }).containsExactly("개요")
        assertThat(view.retry?.status).isEqualTo(AnalysisJobStatus.FAILED)
        assertThat(view.analysisRunning).isFalse()
        assertThat(view.retry?.errorCode).isEqualTo("ANALYSIS_TIMEOUT")
    }

    /** 성공본이 하나도 없으면 진행 중·실패한 잡 자체가 화면이다 — 첫 분석이 그렇다. */
    @Test
    fun `성공한 적이 없으면 실패한 잡을 그대로 돌려준다`() {
        val f = fixtures.memberWithNote()
        val failed = AnalysisJobEntity.create(f.noteId)
        failed.markFailed("ANALYSIS_TIMEOUT", "분석이 제한 시간을 초과했습니다.")
        analysisJobJpaRepository.saveAndFlush(failed)

        val view = service(requireNotNull(f.user.id), f.noteId)

        assertThat(view.status).isEqualTo(AnalysisJobStatus.FAILED)
        assertThat(view.retry).isNull()
        assertThat(view.analysisRunning).isFalse()
    }

    /**
     * **두 조회 사이에 그 잡이 성공할 수 있다.** 확인 없이 얹으면 화면이 **다 만든 요약을
     * 보여주면서 「다시 만드는 중」**이라고 말한다. 실제 경합은 재현이 어려워 DAO 를 그
     * 순간의 모양으로 세운다.
     */
    @Test
    fun `조회 사이에 재요약이 성공하면 재요약 상태를 안 얹는다`() {
        val f = fixtures.memberWithNote()
        val running =
            AnalysisResultView("0K9GVJT2C4Q1Z", f.noteId, AnalysisJobStatus.RUNNING, emptyList(), null, null)
        val succeeded = running.copy(status = AnalysisJobStatus.SUCCEEDED)
        val racing = object : AnalysisJobQueryDao {
            override fun findLatestResultByNoteId(noteId: String) = running
            override fun findLatestSucceededResultByNoteId(noteId: String) = succeeded
        }

        val view = GetLatestAnalysisService(noteAccessHandler, racing)(requireNotNull(f.user.id), f.noteId)

        assertThat(view.status).isEqualTo(AnalysisJobStatus.SUCCEEDED)
        assertThat(view.retry).isNull()
    }

    @Test
    fun `분석 이력이 없으면 예외를 던진다`() {
        val f = fixtures.memberWithNote()

        assertThatThrownBy { service(requireNotNull(f.user.id), requireNotNull(f.note.id)) }
            .isInstanceOf(AnalysisJobNotFoundException::class.java)
    }

    @Test
    fun `타 워크스페이스 멤버는 접근이 거부된다`() {
        val f = fixtures.memberWithNote()
        analysisJobJpaRepository.saveAndFlush(AnalysisJobEntity.create(requireNotNull(f.note.id)))
        val outsider = saveOutsiderUser()

        assertThatThrownBy { service(requireNotNull(outsider.id), requireNotNull(f.note.id)) }
            .isInstanceOf(WorkspaceNotFoundException::class.java)
    }

    private fun saveSucceededJob(noteId: String, content: String): AnalysisJobEntity {
        val job = AnalysisJobEntity.create(noteId)
        job.markSucceeded()
        analysisJobJpaRepository.saveAndFlush(job)
        meetingItemJpaRepository.saveAndFlush(
            MeetingItemEntity.create(requireNotNull(job.id), noteId, MeetingItemKind.OVERVIEW, 0, content),
        )
        return job
    }

    /** 멤버가 아닌 유저 — 다른 워크스페이스에 만들고 멤버십을 붙이지 않는다. */
    private fun saveOutsiderUser(): User = fixtures.user("외부인")
}
