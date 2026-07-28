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
            assertThat(it.meetingStatus).isEqualTo(MeetingStatus.IN_PROGRESS)
            assertThat(it.meetingStartedAt).isNull()
            assertThat(it.lastRecordedAt).isNull()
            assertThat(it.recordedDurationMs).isZero()
        }
    }

    @Test
    fun `완료된 세션 시간을 합산해 노트 녹음 시간을 조회한다`() {
        val workspace = workspaceJpaRepository.saveAndFlush(Workspace.create("제품팀"))
        val project = projectJpaRepository.saveAndFlush(Project.create(requireNotNull(workspace.id), "출시"))
        val recordedNote = noteJpaRepository.saveAndFlush(Note.create(requireNotNull(project.id), "녹음 회의"))
        val emptyNote = noteJpaRepository.saveAndFlush(Note.create(requireNotNull(project.id), "빈 회의"))
        val activeStartedAt = Instant.parse("2026-07-15T00:00:00Z")
        val firstCompletedStartedAt = Instant.parse("2026-07-15T01:00:00Z")
        val secondCompletedStartedAt = Instant.parse("2026-07-15T02:00:00Z")

        saveActiveSession(requireNotNull(recordedNote.id), activeStartedAt)
        saveCompletedSession(requireNotNull(recordedNote.id), firstCompletedStartedAt)
        saveCompletedSession(requireNotNull(recordedNote.id), secondCompletedStartedAt)

        val notes = noteQueryDao.findAllByProjectId(requireNotNull(project.id))

        val result = notes.single { it.noteId == recordedNote.id }
        assertThat(result.meetingStartedAt).isEqualTo(activeStartedAt)
        assertThat(result.lastRecordedAt).isEqualTo(secondCompletedStartedAt)
        assertThat(result.recordedDurationMs).isEqualTo(20_000)
        val emptyResult = notes.single { it.noteId == emptyNote.id }
        assertThat(emptyResult.meetingStartedAt).isNull()
        assertThat(emptyResult.lastRecordedAt).isNull()
        assertThat(emptyResult.recordedDurationMs).isZero()
    }

    @Test
    fun `상세 조회용 회의 시작 시각은 최초 활성 세션에서 구한다`() {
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

        assertThat(noteQueryDao.findMeetingStartedAtByNoteId(requireNotNull(note.id))).isEqualTo(firstStartedAt)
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
