package com.heymoa.note.infra.persistence

import com.heymoa.note.application.NoteQueryDao
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.Note
import com.heymoa.project.domain.Project
import com.heymoa.project.infra.persistence.ProjectJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.infra.persistence.TranscriptionSessionJpaRepository
import com.heymoa.user.domain.User
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant

class NoteQueryDaoIT(
    private val noteQueryDao: NoteQueryDao,
    private val noteJpaRepository: NoteJpaRepository,
    private val projectJpaRepository: ProjectJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val transcriptionSessionJpaRepository: TranscriptionSessionJpaRepository,
    private val userJpaRepository: UserJpaRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `프로젝트의 노트를 최신순으로 조회하고 다른 프로젝트 노트는 제외한다`() {
        val workspace = workspaceJpaRepository.saveAndFlush(Workspace.create("제품팀"))
        val workspaceId = requireNotNull(workspace.id)
        val project = projectJpaRepository.saveAndFlush(Project.create(workspaceId, "출시"))
        val otherProject = projectJpaRepository.saveAndFlush(Project.create(workspaceId, "운영"))
        val first = noteJpaRepository.saveAndFlush(Note.create(requireNotNull(project.id), "첫 회의"))
        val second = noteJpaRepository.saveAndFlush(Note.create(requireNotNull(project.id), "둘째 회의"))
        noteJpaRepository.saveAndFlush(Note.create(requireNotNull(otherProject.id), "다른 회의"))

        val notes = noteQueryDao.findAllByProjectId(requireNotNull(project.id))

        assertThat(notes.map { it.noteId }).containsExactly(second.id, first.id)
        assertThat(notes.map { it.title }).containsExactly("둘째 회의", "첫 회의")
        assertThat(notes).allSatisfy {
            assertThat(it.meetingStatus).isEqualTo(MeetingStatus.NOT_STARTED)
            assertThat(it.meetingStartedAt).isNull()
            assertThat(it.activeSessionStartedAt).isNull()
            assertThat(it.lastRecordedAt).isNull()
            assertThat(it.recordedDurationMs).isZero()
        }
    }

    @Test
    fun `종료된 활성 구간만 누적하고 현재 활성 세션 시작 시각을 조회한다`() {
        val workspace = workspaceJpaRepository.saveAndFlush(Workspace.create("제품팀"))
        val project = projectJpaRepository.saveAndFlush(Project.create(requireNotNull(workspace.id), "출시"))
        val recordedNote = noteJpaRepository.saveAndFlush(Note.create(requireNotNull(project.id), "녹음 회의"))
        val noteId = requireNotNull(recordedNote.id)
        val firstStartedAt = Instant.parse("2026-07-15T00:00:00Z")
        val secondStartedAt = Instant.parse("2026-07-15T00:00:20Z")

        saveCompletedSession(noteId, firstStartedAt)

        var result = noteQueryDao.findAllByProjectId(requireNotNull(project.id)).single()
        assertThat(result.recordedDurationMs).isEqualTo(10_000)
        assertThat(result.activeSessionStartedAt).isNull()

        val activeSession = saveActiveSession(noteId, secondStartedAt)

        result = noteQueryDao.findAllByProjectId(requireNotNull(project.id)).single()
        assertThat(result.recordedDurationMs).isEqualTo(10_000)
        assertThat(result.activeSessionStartedAt).isEqualTo(secondStartedAt)

        activeSession.interrupt(
            com.heymoa.transcription.domain.TranscriptionSessionEndReason.CLIENT_DISCONNECTED,
            secondStartedAt.plusSeconds(7),
        )
        transcriptionSessionJpaRepository.saveAndFlush(activeSession)

        result = noteQueryDao.findAllByProjectId(requireNotNull(project.id)).single()
        assertThat(result.recordedDurationMs).isEqualTo(17_000)
        assertThat(result.activeSessionStartedAt).isNull()

        transcriptionSessionJpaRepository.saveAndFlush(
            TranscriptionSession.create(noteId, secondStartedAt.plusSeconds(60)),
        )

        result = noteQueryDao.findAllByProjectId(requireNotNull(project.id)).single()
        assertThat(result.recordedDurationMs).isEqualTo(17_000)
        assertThat(result.activeSessionStartedAt).isNull()
    }

    @Test
    fun `상세 조회도 목록과 같은 회의 시간 스냅샷을 반환한다`() {
        val workspace = workspaceJpaRepository.saveAndFlush(Workspace.create("제품팀"))
        val project = projectJpaRepository.saveAndFlush(Project.create(requireNotNull(workspace.id), "출시"))
        val note = noteJpaRepository.saveAndFlush(Note.create(requireNotNull(project.id), "회의"))
        val firstStartedAt = Instant.parse("2026-07-15T00:00:00Z")
        val secondStartedAt = Instant.parse("2026-07-15T01:00:00Z")

        transcriptionSessionJpaRepository.saveAndFlush(
            TranscriptionSession.create(requireNotNull(note.id), firstStartedAt.minusSeconds(60)),
        )
        saveCompletedSession(requireNotNull(note.id), firstStartedAt)
        saveCompletedSession(requireNotNull(note.id), secondStartedAt)

        val snapshot = noteQueryDao.findTimingSnapshotByNoteId(requireNotNull(note.id))
        val listProjection = noteQueryDao.findAllByProjectId(requireNotNull(project.id)).single()

        assertThat(snapshot.meetingStartedAt).isEqualTo(firstStartedAt)
        assertThat(snapshot.recordedDurationMs).isEqualTo(20_000)
        assertThat(snapshot.activeSessionStartedAt).isNull()
        assertThat(listProjection.meetingStartedAt).isEqualTo(snapshot.meetingStartedAt)
        assertThat(listProjection.recordedDurationMs).isEqualTo(snapshot.recordedDurationMs)
        assertThat(listProjection.activeSessionStartedAt).isEqualTo(snapshot.activeSessionStartedAt)
    }

    @Test
    fun `회의 시작자가 있으면 이름과 함께 조회하고 없으면 null을 반환한다`() {
        val workspace = workspaceJpaRepository.saveAndFlush(Workspace.create("제품팀"))
        val project = projectJpaRepository.saveAndFlush(Project.create(requireNotNull(workspace.id), "출시"))
        val starter = userJpaRepository.saveAndFlush(
            User("시작자", "starter@example.com", null, requireNotNull(workspace.id)),
        )
        val startedNote = Note.create(requireNotNull(project.id), "시작된 회의")
        startedNote.startMeetingBy(requireNotNull(starter.id))
        noteJpaRepository.saveAndFlush(startedNote)
        val freshNote = noteJpaRepository.saveAndFlush(Note.create(requireNotNull(project.id), "시작 전 회의"))

        val notes = noteQueryDao.findAllByProjectId(requireNotNull(project.id))

        val started = notes.single { it.noteId == startedNote.id }
        assertThat(started.meetingStartedBy?.userId).isEqualTo(starter.id)
        assertThat(started.meetingStartedBy?.name).isEqualTo("시작자")
        val fresh = notes.single { it.noteId == freshNote.id }
        assertThat(fresh.meetingStartedBy).isNull()
    }

    private fun saveCompletedSession(noteId: String, startedAt: Instant): TranscriptionSession {
        val session = TranscriptionSession.create(noteId, startedAt.plusSeconds(30))
        session.activate(startedAt)
        session.complete(startedAt.plusSeconds(10))
        return transcriptionSessionJpaRepository.saveAndFlush(session)
    }

    private fun saveActiveSession(noteId: String, startedAt: Instant): TranscriptionSession {
        val session = TranscriptionSession.create(noteId, startedAt.plusSeconds(30))
        session.activate(startedAt)
        return transcriptionSessionJpaRepository.saveAndFlush(session)
    }
}
