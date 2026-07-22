package com.heymoa.agentcontext.application

import com.heymoa.agentchat.saveMemberWithNote
import com.heymoa.analysis.domain.AnalysisJob
import com.heymoa.analysis.infra.persistence.AnalysisJobJpaRepository
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.project.infra.persistence.ProjectJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.infra.persistence.TranscriptSegmentJpaRepository
import com.heymoa.transcription.infra.persistence.TranscriptionSessionJpaRepository
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Instant

class GetInternalNoteContextServiceIT(
    private val service: GetInternalNoteContextService,
    private val analysisJobJpaRepository: AnalysisJobJpaRepository,
    private val transcriptionSessionJpaRepository: TranscriptionSessionJpaRepository,
    private val transcriptSegmentJpaRepository: TranscriptSegmentJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val memberJpaRepository: WorkspaceMemberJpaRepository,
    private val projectJpaRepository: ProjectJpaRepository,
    private val noteJpaRepository: NoteJpaRepository,
) : AbstractIntegrationTest() {
    private fun fixture() = saveMemberWithNote(
        workspaceJpaRepository,
        userJpaRepository,
        memberJpaRepository,
        projectJpaRepository,
        noteJpaRepository,
    )

    @Test
    fun `전사를 시간순으로, 성공한 분석과 함께 반환한다`() {
        val fixture = fixture()
        val session = TranscriptionSession.create(fixture.noteId, Instant.now().plusSeconds(600))
        session.activate(Instant.now())
        transcriptionSessionJpaRepository.saveAndFlush(session)
        val sessionId = requireNotNull(session.id)
        transcriptSegmentJpaRepository.saveAndFlush(TranscriptSegment.create(sessionId, 2, "둘째 발화", 5000, 8000))
        transcriptSegmentJpaRepository.saveAndFlush(TranscriptSegment.create(sessionId, 1, "첫 발화", 0, 4000))
        val job = AnalysisJob.create(fixture.noteId)
        job.markSucceeded("개요", "액션", "인사이트")
        analysisJobJpaRepository.saveAndFlush(job)

        val context = service(fixture.noteId)

        assertThat(context.noteId).isEqualTo(fixture.noteId)
        assertThat(context.transcript.map { it.text }).containsExactly("첫 발화", "둘째 발화")
        assertThat(context.transcript.map { it.startMs }).containsExactly(0L, 5000L)
        assertThat(context.analysis?.overview).isEqualTo("개요")
    }

    @Test
    fun `재분석이 실패해도 이전 성공 요약을 유지한다`() {
        val fixture = fixture()
        val succeeded = AnalysisJob.create(fixture.noteId)
        succeeded.markSucceeded("개요", "액션", "인사이트")
        analysisJobJpaRepository.saveAndFlush(succeeded)
        val retriedAndFailed = AnalysisJob.create(fixture.noteId)
        retriedAndFailed.markFailed("LLM_PROVIDER_ERROR", "장애")
        analysisJobJpaRepository.saveAndFlush(retriedAndFailed)

        val context = service(fixture.noteId)

        assertThat(context.analysis?.overview).isEqualTo("개요")
    }

    @Test
    fun `분석 전이거나 실패한 분석뿐이면 analysis가 null이다`() {
        val fixture = fixture()
        val job = AnalysisJob.create(fixture.noteId)
        job.markFailed("LLM_PROVIDER_ERROR", "장애")
        analysisJobJpaRepository.saveAndFlush(job)

        val context = service(fixture.noteId)

        assertThat(context.transcript).isEmpty()
        assertThat(context.analysis).isNull()
    }

    @Test
    fun `노트가 없으면 예외를 던진다`() {
        assertThatThrownBy { service("0000000000000") }
            .isInstanceOf(NoteNotFoundException::class.java)
    }
}
