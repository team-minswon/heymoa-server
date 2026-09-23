package com.heymoa.note.infra.persistence

import com.heymoa.note.application.NoteQueryDao
import com.heymoa.note.application.dto.NoteUserInfo
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.infra.persistence.TranscriptionSessionJpaRepository
import com.heymoa.user.domain.User
import com.heymoa.user.infra.persistence.UserJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant

class NoteQueryDaoIT(
    private val noteQueryDao: NoteQueryDao,
    private val noteJpaRepository: NoteJpaRepository,
    private val transcriptionSessionJpaRepository: TranscriptionSessionJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    /**
     * 워크스페이스 단위 조회는 **프로젝트 경계를 넘고 워크스페이스 경계는 안 넘는다.**
     * 조립부를 한 벌로 뒀으므로 정렬도 프로젝트 단위와 같아야 한다 — 두 곳에 순서가 생기면
     * 팬아웃을 없애도 화면의 순서가 갈린다.
     */
    @Test
    fun `워크스페이스의 노트를 프로젝트를 가로질러 같은 순서로 조회한다`() {
        val workspace = fixtures.workspace()
        val project = fixtures.project(workspace, "출시")
        val otherProject = fixtures.project(workspace, "운영")
        val otherWorkspace = fixtures.workspace("남의 팀")
        val first = fixtures.note(project, "첫 회의")
        val second = fixtures.note(otherProject, "둘째 회의")
        fixtures.note(fixtures.project(otherWorkspace), "남의 회의")

        val notes = noteQueryDao.findAllByWorkspaceId(requireNotNull(workspace.id))

        assertThat(notes.map { it.title }).containsExactly("둘째 회의", "첫 회의")
        assertThat(notes.map { it.noteId }).containsExactly(second.id, first.id)
        // 이름이 실려야 화면이 프로젝트 목록을 따로 받지 않는다 — 그것이 곧 다시 팬아웃이다.
        assertThat(notes.single { it.noteId == first.id }.projectName).isEqualTo("출시")
        assertThat(notes.single { it.noteId == second.id }.projectName).isEqualTo("운영")
    }

    @Test
    fun `프로젝트의 노트를 최신순으로 조회하고 다른 프로젝트 노트는 제외한다`() {
        val workspace = fixtures.workspace()
        val project = fixtures.project(workspace)
        val otherProject = fixtures.project(workspace, "운영")
        val first = fixtures.note(project, "첫 회의")
        val second = fixtures.note(project, "둘째 회의")
        fixtures.note(otherProject, "다른 회의")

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
        val project = fixtures.project(fixtures.workspace())
        val recordedNote = fixtures.note(project, "녹음 회의")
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
            TranscriptionSession.create(noteId, null, secondStartedAt.plusSeconds(60)),
        )

        result = noteQueryDao.findAllByProjectId(requireNotNull(project.id)).single()
        assertThat(result.recordedDurationMs).isEqualTo(17_000)
        assertThat(result.activeSessionStartedAt).isNull()
    }

    @Test
    fun `상세 조회도 목록과 같은 회의 시간 스냅샷을 반환한다`() {
        val project = fixtures.project(fixtures.workspace())
        val note = fixtures.note(project)
        val firstStartedAt = Instant.parse("2026-07-15T00:00:00Z")
        val secondStartedAt = Instant.parse("2026-07-15T01:00:00Z")

        transcriptionSessionJpaRepository.saveAndFlush(
            TranscriptionSession.create(requireNotNull(note.id), null, firstStartedAt.minusSeconds(60)),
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
    fun `목록은 노트에 저장된 시작 시각을 우선하고 구 서버 행은 세션으로 보정한다`() {
        val project = fixtures.project(fixtures.workspace())
        val current = fixtures.note(project, "컬럼 값")
        val legacy = fixtures.note(project, "롤링 중 구 서버 값")
        val oldSessionAt = Instant.parse("2026-07-15T00:00:00Z")
        val storedAt = oldSessionAt.plusSeconds(5)
        saveCompletedSession(requireNotNull(current.id), oldSessionAt)
        current.markMeetingStartedAt(storedAt)
        noteJpaRepository.saveAndFlush(current)
        saveCompletedSession(requireNotNull(legacy.id), oldSessionAt)

        val notes = noteQueryDao.findAllByProjectId(requireNotNull(project.id))

        assertThat(notes.single { it.noteId == current.id }.meetingStartedAt).isEqualTo(storedAt)
        assertThat(notes.single { it.noteId == legacy.id }.meetingStartedAt).isEqualTo(oldSessionAt)
    }

    @Test
    fun `회의 시작자를 참여자와 같은 모양으로 조회하고 시작 전이면 null을 반환한다`() {
        val workspace = fixtures.workspace()
        val project = fixtures.project(workspace)
        // 이미지가 단언 대상이라 값을 준다.
        val starter = fixtures.user("시작자", "starter@example.com", "https://cdn.example.com/starter.png")
        val startedNote = fixtures.note(project, "시작된 회의")
        startedNote.startMeetingBy(requireNotNull(starter.id))
        noteJpaRepository.saveAndFlush(startedNote)
        val freshNote = fixtures.note(project, "시작 전 회의")

        val notes = noteQueryDao.findAllByProjectId(requireNotNull(project.id))

        // 시작자를 참여자로 등록하지 않았다 — 그래도 email·image가 채워져야 한다. 예전에는 이 자리가
        // userId·name뿐이라 web이 참여자 목록에서 이미지를 빌려 왔고, 이 회의에서는 빌릴 데가 없었다.
        val started = notes.single { it.noteId == startedNote.id }
        assertThat(started.participants).isEmpty()
        assertThat(started.meetingStartedBy).isEqualTo(
            NoteUserInfo(
                requireNotNull(starter.id),
                "시작자",
                "starter@example.com",
                "https://cdn.example.com/starter.png",
            ),
        )
        val fresh = notes.single { it.noteId == freshNote.id }
        assertThat(fresh.meetingStartedBy).isNull()
    }

    @Test
    fun `기록을 시작한 순서 내림차순으로 세우고 기록 전 노트는 만든 시각으로 세운다`() {
        val project = fixtures.project(fixtures.workspace())
        // **만든 순서와 기록한 순서를 일부러 엇갈리게 둔다.** 둘이 같으면 createdAt으로 세우던
        // 예전 구현도 같은 답을 내서, 이 테스트가 통과해도 정렬이 바뀌었다는 것을 보증하지 못한다.
        val laterRecorded = fixtures.note(project, "나중에 기록한 회의")
        val earlierRecorded = fixtures.note(project, "먼저 기록한 회의")
        val neverRecorded = fixtures.note(project, "아직 기록하지 않은 회의")
        saveCompletedSession(requireNotNull(laterRecorded.id), Instant.parse("2026-07-16T00:00:00Z"))
        saveCompletedSession(requireNotNull(earlierRecorded.id), Instant.parse("2026-07-15T00:00:00Z"))

        val notes = noteQueryDao.findAllByProjectId(requireNotNull(project.id))

        // 기록이 없는 노트는 만든 시각(지금)으로 서므로 맨 위다 — 방금 만든 노트가 바닥에
        // 가라앉지 않아야 한다. createdAt으로 세우면 아래 둘의 순서가 뒤집힌다.
        assertThat(notes.map { it.noteId })
            .containsExactly(neverRecorded.id, laterRecorded.id, earlierRecorded.id)
    }

    private fun saveCompletedSession(noteId: String, startedAt: Instant): TranscriptionSession {
        val session = TranscriptionSession.create(noteId, null, startedAt.plusSeconds(30))
        session.activate(startedAt, 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
        session.complete(startedAt.plusSeconds(10))
        return transcriptionSessionJpaRepository.saveAndFlush(session)
    }

    private fun saveActiveSession(noteId: String, startedAt: Instant): TranscriptionSession {
        val session = TranscriptionSession.create(noteId, null, startedAt.plusSeconds(30))
        session.activate(startedAt, 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
        return transcriptionSessionJpaRepository.saveAndFlush(session)
    }
}
