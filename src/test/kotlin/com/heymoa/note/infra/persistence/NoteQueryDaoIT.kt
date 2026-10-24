package com.heymoa.note.infra.persistence

import com.heymoa.note.application.NoteParticipantRepository
import com.heymoa.note.application.NoteQueryDao
import com.heymoa.note.application.dto.NoteListCursor
import com.heymoa.note.application.dto.NoteListProjection
import com.heymoa.note.application.dto.NoteUserInfo
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.NoteParticipant
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.NoteStore
import com.heymoa.support.fixture.TranscriptionSessionStore
import com.heymoa.support.fixture.UserStore
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.user.domain.User
import jakarta.persistence.EntityManagerFactory
import org.assertj.core.api.Assertions.assertThat
import org.hibernate.SessionFactory
import org.junit.jupiter.api.Test
import java.time.Instant

class NoteQueryDaoIT(
    private val noteQueryDao: NoteQueryDao,
    private val noteStore: NoteStore,
    private val transcriptionSessionJpaRepository: TranscriptionSessionStore,
    private val userStore: UserStore,
    private val noteParticipantRepository: NoteParticipantRepository,
    private val fixtures: Fixtures,
    private val entityManagerFactory: EntityManagerFactory,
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

        val notes = noteQueryDao.findPageByWorkspaceId(requireNotNull(workspace.id)).notes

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

        val notes = noteQueryDao.findPageByProjectId(requireNotNull(project.id)).notes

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

        var result = noteQueryDao.findPageByProjectId(requireNotNull(project.id)).notes.single()
        assertThat(result.recordedDurationMs).isEqualTo(10_000)
        assertThat(result.activeSessionStartedAt).isNull()

        val activeSession = saveActiveSession(noteId, secondStartedAt)

        result = noteQueryDao.findPageByProjectId(requireNotNull(project.id)).notes.single()
        assertThat(result.recordedDurationMs).isEqualTo(10_000)
        assertThat(result.activeSessionStartedAt).isEqualTo(secondStartedAt)

        activeSession.interrupt(
            com.heymoa.shared.domain.TranscriptionSessionEndReason.CLIENT_DISCONNECTED,
            secondStartedAt.plusSeconds(7),
        )
        transcriptionSessionJpaRepository.saveAndFlush(activeSession)

        result = noteQueryDao.findPageByProjectId(requireNotNull(project.id)).notes.single()
        assertThat(result.recordedDurationMs).isEqualTo(17_000)
        assertThat(result.activeSessionStartedAt).isNull()

        transcriptionSessionJpaRepository.saveAndFlush(
            TranscriptionSession.create(noteId, null, secondStartedAt.plusSeconds(60)),
        )

        result = noteQueryDao.findPageByProjectId(requireNotNull(project.id)).notes.single()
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
        val listProjection = noteQueryDao.findPageByProjectId(requireNotNull(project.id)).notes.single()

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
        noteStore.saveAndFlush(current)
        saveCompletedSession(requireNotNull(legacy.id), oldSessionAt)

        val notes = noteQueryDao.findPageByProjectId(requireNotNull(project.id)).notes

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
        noteStore.saveAndFlush(startedNote)
        val freshNote = fixtures.note(project, "시작 전 회의")

        val notes = noteQueryDao.findPageByProjectId(requireNotNull(project.id)).notes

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

        val notes = noteQueryDao.findPageByProjectId(requireNotNull(project.id)).notes

        // 기록이 없는 노트는 만든 시각(지금)으로 서므로 맨 위다 — 방금 만든 노트가 바닥에
        // 가라앉지 않아야 한다. createdAt으로 세우면 아래 둘의 순서가 뒤집힌다.
        assertThat(notes.map { it.noteId })
            .containsExactly(neverRecorded.id, laterRecorded.id, earlierRecorded.id)
    }

    /** 같은 정렬 키(세션 시작 시각)를 가진 노트 둘이 쪽 경계에 걸리게 두고, 쪽 크기 1~3 으로 끝까지 이어 붙인다. */
    @Test
    fun `쪽으로 끊어 이어 읽은 결과가 쪽 없이 읽은 전건과 같다`() {
        val project = fixtures.project(fixtures.workspace())
        val sameStart = Instant.parse("2026-07-15T00:00:00Z")
        val tiedA = fixtures.note(project, "같은 시각 A")
        val tiedB = fixtures.note(project, "같은 시각 B")
        val earlier = fixtures.note(project, "더 이른 회의")
        val later = fixtures.note(project, "더 늦은 회의")
        val unrecorded = fixtures.note(project, "기록 전 회의")
        saveCompletedSession(requireNotNull(tiedA.id), sameStart)
        saveCompletedSession(requireNotNull(tiedB.id), sameStart)
        saveCompletedSession(requireNotNull(earlier.id), sameStart.minusSeconds(3600))
        saveCompletedSession(requireNotNull(later.id), sameStart.plusSeconds(3600))
        // 컬럼에 저장된 시작 시각이 있는 노트와 없는(세션 fallback) 노트가 섞인다.
        earlier.markMeetingStartedAt(sameStart.minusSeconds(3600))
        noteStore.saveAndFlush(earlier)
        val projectId = requireNotNull(project.id)

        val all = noteQueryDao.findPageByProjectId(projectId)

        assertThat(all.hasMore).isFalse()
        assertThat(all.nextCursor).isNull()
        assertThat(all.notes).hasSize(5)
        assertThat(all.notes.first().noteId).isEqualTo(unrecorded.id)
        // 같은 키는 id 내림차순이다.
        val tied = all.notes.filter { it.noteId == tiedA.id || it.noteId == tiedB.id }.map { it.noteId }
        assertThat(tied).isEqualTo(listOf(requireNotNull(tiedA.id), requireNotNull(tiedB.id)).sortedDescending())

        for (size in 1..3) {
            val collected = mutableListOf<NoteListProjection>()
            var cursor: NoteListCursor? = null
            do {
                val page = noteQueryDao.findPageByProjectId(projectId, size, cursor)
                assertThat(page.notes.size).isLessThanOrEqualTo(size)
                collected += page.notes
                cursor = page.nextCursor
                assertThat(page.hasMore).isEqualTo(cursor != null)
            } while (cursor != null)
            assertThat(collected).isEqualTo(all.notes)
        }
    }

    @Test
    fun `워크스페이스 목록도 쪽으로 끊어 읽고 다른 워크스페이스는 섞이지 않는다`() {
        val workspace = fixtures.workspace()
        val projectA = fixtures.project(workspace, "출시")
        val projectB = fixtures.project(workspace, "운영")
        val ids = listOf(projectA, projectB, projectA, projectB, projectA).map { requireNotNull(fixtures.note(it).id) }
        fixtures.note(fixtures.project(fixtures.workspace("남의 팀")), "남의 회의")
        val workspaceId = requireNotNull(workspace.id)
        val all = noteQueryDao.findPageByWorkspaceId(workspaceId).notes
        assertThat(all.map { it.noteId }).containsExactlyInAnyOrderElementsOf(ids)

        val first = noteQueryDao.findPageByWorkspaceId(workspaceId, 2)
        assertThat(first.hasMore).isTrue()
        val second = noteQueryDao.findPageByWorkspaceId(workspaceId, 2, first.nextCursor)
        val third = noteQueryDao.findPageByWorkspaceId(workspaceId, 2, second.nextCursor)

        assertThat(third.hasMore).isFalse()
        assertThat(first.notes + second.notes + third.notes).isEqualTo(all)
    }

    @Test
    fun `쪽 크기가 전건과 같으면 더 없다고 답한다`() {
        val project = fixtures.project(fixtures.workspace())
        fixtures.note(project, "하나")
        fixtures.note(project, "둘")

        val page = noteQueryDao.findPageByProjectId(requireNotNull(project.id), 2)

        assertThat(page.notes).hasSize(2)
        assertThat(page.hasMore).isFalse()
        assertThat(page.nextCursor).isNull()
    }

    @Test
    fun `참여자와 녹음 지표는 자른 쪽의 노트에 맞게 붙는다`() {
        val workspace = fixtures.workspace()
        val project = fixtures.project(workspace)
        val old = fixtures.note(project, "오래된 회의")
        val recent = fixtures.note(project, "최근 회의")
        val oldId = requireNotNull(old.id)
        val recentId = requireNotNull(recent.id)
        saveCompletedSession(oldId, Instant.parse("2026-07-15T00:00:00Z"))
        saveCompletedSession(recentId, Instant.parse("2026-07-16T00:00:00Z"))
        saveCompletedSession(recentId, Instant.parse("2026-07-16T01:00:00Z"))
        val alice = fixtures.user("앨리스")
        val bob = fixtures.user("밥")
        noteParticipantRepository.saveAll(
            listOf(
                NoteParticipant.member(recentId, requireNotNull(alice.id)),
                NoteParticipant.member(oldId, requireNotNull(bob.id)),
            ),
        )

        val first = noteQueryDao.findPageByProjectId(requireNotNull(project.id), 1)
        val second = noteQueryDao.findPageByProjectId(requireNotNull(project.id), 1, first.nextCursor)

        assertThat(first.notes.single().noteId).isEqualTo(recentId)
        assertThat(first.notes.single().participants.map { it.name }).containsExactly("앨리스")
        assertThat(first.notes.single().recordedDurationMs).isEqualTo(20_000)
        assertThat(second.notes.single().noteId).isEqualTo(oldId)
        assertThat(second.notes.single().participants.map { it.name }).containsExactly("밥")
        assertThat(second.notes.single().recordedDurationMs).isEqualTo(10_000)
        assertThat(second.hasMore).isFalse()
    }

    /** 커서는 쪽을 자른 SQL 의 정렬 키다 — `meetingStartedAt` 컬럼이 null 이라 세션 시각으로 정렬된 노트가 경계에 걸려도 같다. */
    @Test
    fun `컬럼이 비어 세션 시각으로 정렬된 노트가 쪽 경계에 걸려도 커서는 정렬 키와 같다`() {
        val project = fixtures.project(fixtures.workspace())
        val projectId = requireNotNull(project.id)
        val sessionStart = Instant.parse("2026-07-15T00:00:00Z")
        val legacy = fixtures.note(project, "컬럼 없는 회의")
        val newer = fixtures.note(project, "더 늦은 회의")
        val older = fixtures.note(project, "더 이른 회의")
        saveCompletedSession(requireNotNull(legacy.id), sessionStart)
        saveCompletedSession(requireNotNull(newer.id), sessionStart.plusSeconds(3600))
        saveCompletedSession(requireNotNull(older.id), sessionStart.minusSeconds(3600))
        val all = noteQueryDao.findPageByProjectId(projectId).notes
        assertThat(all.map { it.noteId }).containsExactly(newer.id, legacy.id, older.id)

        val first = noteQueryDao.findPageByProjectId(projectId, 2)

        assertThat(first.notes.map { it.noteId }).containsExactly(newer.id, legacy.id)
        assertThat(first.nextCursor).isEqualTo(NoteListCursor(sessionStart, requireNotNull(legacy.id)))
        val second = noteQueryDao.findPageByProjectId(projectId, 2, first.nextCursor)
        assertThat(first.notes + second.notes).isEqualTo(all)
    }

    @Test
    fun `쪽 크기 없이 커서만 주면 커서 뒤의 전건을 돌려준다`() {
        val project = fixtures.project(fixtures.workspace())
        val projectId = requireNotNull(project.id)
        val start = Instant.parse("2026-07-15T00:00:00Z")
        val notes = (0L..3L).map {
            fixtures.note(project, "회의 $it").also { n ->
                saveCompletedSession(requireNotNull(n.id), start.plusSeconds(it * 60))
            }
        }
        val all = noteQueryDao.findPageByProjectId(projectId).notes
        assertThat(all.map { it.noteId }).isEqualTo(notes.map { it.id }.reversed())

        val rest = noteQueryDao.findPageByProjectId(
            projectId,
            null,
            NoteListCursor(start.plusSeconds(120), requireNotNull(notes[2].id)),
        )

        assertThat(rest.hasMore).isFalse()
        assertThat(rest.nextCursor).isNull()
        assertThat(rest.notes.map { it.noteId }).containsExactly(notes[1].id, notes[0].id)
    }

    /** 자른 뒤 거르면 뒤쪽 쪽의 중지 회의가 빠진다. 거르기는 쪽을 자르기 전이어야 한다(APP-1310). */
    @Test
    fun `중지 필터는 쪽을 자르기 전에 걸려 커서로 끝까지 읽어도 중지 노트가 빠지지 않는다`() {
        val workspace = fixtures.workspace()
        val projectA = fixtures.project(workspace, "출시")
        val projectB = fixtures.project(workspace, "운영")
        val starter = requireNotNull(fixtures.user().id)
        val start = Instant.parse("2026-07-15T00:00:00Z")
        val paused = mutableListOf<String>()
        (0L until 7L).forEach { i ->
            val note = fixtures.note(if (i % 2 == 0L) projectA else projectB, "회의 $i")
            saveCompletedSession(requireNotNull(note.id), start.plusSeconds(i * 60))
            // 중지·진행 중이 섞여 쪽 경계마다 걸리게 둔다.
            if (i % 3 != 1L) {
                pause(note, starter)
                paused += requireNotNull(note.id)
            }
        }
        fixtures.note(fixtures.project(fixtures.workspace("남의 팀")), "남의 회의").also { pause(it, starter) }
        val workspaceId = requireNotNull(workspace.id)
        val expected = noteQueryDao.findPageByWorkspaceId(workspaceId).notes.filter {
            it.meetingStatus == MeetingStatus.PAUSED
        }
        assertThat(expected.map { it.noteId }).containsExactlyInAnyOrderElementsOf(paused)

        for (size in 1..3) {
            val collected = mutableListOf<NoteListProjection>()
            var cursor: NoteListCursor? = null
            do {
                val page = noteQueryDao.findPageByWorkspaceId(workspaceId, size, cursor, MeetingStatus.PAUSED)
                // 쪽이 꽉 차지 않았는데 뒤가 있다고 하면 자른 뒤 거른 것이다.
                if (page.hasMore) assertThat(page.notes).hasSize(size)
                collected += page.notes
                cursor = page.nextCursor
            } while (cursor != null)
            assertThat(collected).isEqualTo(expected)
        }
        val projectPaused = noteQueryDao.findPageByProjectId(requireNotNull(projectA.id), 1, null, MeetingStatus.PAUSED)
        assertThat(projectPaused.notes.single().meetingStatus).isEqualTo(MeetingStatus.PAUSED)
    }

    @Test
    fun `중지 시각은 녹음이 시작된 마지막 세션의 종료 시각이고 READY 만료 시도는 세지 않는다`() {
        val project = fixtures.project(fixtures.workspace())
        val starter = requireNotNull(fixtures.user().id)
        val first = Instant.parse("2026-07-15T00:00:00Z")
        val second = Instant.parse("2026-07-15T01:00:00Z")
        val pausedNote = fixtures.note(project, "중지된 회의")
        val pausedId = requireNotNull(pausedNote.id)
        saveCompletedSession(pausedId, first)
        saveCompletedSession(pausedId, second)
        // 재개를 눌렀지만 마이크가 안 붙어 READY 만료로 끝난 시도. 녹음이 시작되지 않았으니 기산점이 아니다.
        transcriptionSessionJpaRepository.saveAndFlush(
            TranscriptionSession.create(pausedId, null, second.plusSeconds(3600)).apply {
                interrupt(
                    com.heymoa.shared.domain.TranscriptionSessionEndReason.CLIENT_DISCONNECTED,
                    second.plusSeconds(3660),
                )
            },
        )
        pause(pausedNote, starter)
        val running = fixtures.note(project, "진행 중 회의")
        saveCompletedSession(requireNotNull(running.id), first)

        val notes = noteQueryDao.findPageByProjectId(requireNotNull(project.id)).notes.associateBy { it.noteId }

        assertThat(notes.getValue(pausedId).pausedAt).isEqualTo(second.plusSeconds(10))
        assertThat(notes.getValue(requireNotNull(running.id)).pausedAt).isNull()
    }

    /** 중지 시각은 이미 붙이던 녹음 지표 조회에 얹었다. 필터를 걸어도 문장 수가 늘면 안 된다. */
    @Test
    fun `중지 필터를 걸어도 목록 조회의 SQL 문장 수는 같다`() {
        val workspace = fixtures.workspace()
        val project = fixtures.project(workspace)
        val starter = requireNotNull(fixtures.user().id)
        repeat(4) { i ->
            val note = fixtures.note(project, "회의 $i")
            saveCompletedSession(requireNotNull(note.id), Instant.parse("2026-07-15T00:00:00Z").plusSeconds(i * 60L))
            if (i % 2 == 0) pause(note, starter)
        }
        val workspaceId = requireNotNull(workspace.id)
        val statistics = entityManagerFactory.unwrap(SessionFactory::class.java).statistics
        val wasEnabled = statistics.isStatisticsEnabled
        statistics.isStatisticsEnabled = true
        try {
            fun statementsOf(meetingStatus: MeetingStatus?): Long {
                statistics.clear()
                val page = noteQueryDao.findPageByWorkspaceId(workspaceId, 2, null, meetingStatus)
                assertThat(page.notes).isNotEmpty()
                return statistics.prepareStatementCount
            }
            assertThat(statementsOf(MeetingStatus.PAUSED)).isEqualTo(statementsOf(null))
        } finally {
            statistics.clear()
            statistics.isStatisticsEnabled = wasEnabled
        }
    }

    private fun pause(note: com.heymoa.note.domain.Note, starter: String) {
        note.startMeetingBy(starter)
        note.pauseMeeting()
        noteStore.saveAndFlush(note)
    }

    private fun saveCompletedSession(noteId: String, startedAt: Instant): TranscriptionSession {
        val session = TranscriptionSession.create(noteId, null, startedAt.plusSeconds(30))
        // 활성화처럼 원점은 지금까지의 회의 축 끝이다
        session.activate(startedAt, axisEndMs(noteId), CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
        session.complete(startedAt.plusSeconds(10))
        return transcriptionSessionJpaRepository.saveAndFlush(session)
    }

    private fun axisEndMs(noteId: String) = noteQueryDao.findTimingSnapshotByNoteId(noteId).recordedDurationMs

    private fun saveActiveSession(noteId: String, startedAt: Instant): TranscriptionSession {
        val session = TranscriptionSession.create(noteId, null, startedAt.plusSeconds(30))
        // 활성화처럼 원점은 지금까지의 회의 축 끝이다
        session.activate(startedAt, axisEndMs(noteId), CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
        return transcriptionSessionJpaRepository.saveAndFlush(session)
    }
}
