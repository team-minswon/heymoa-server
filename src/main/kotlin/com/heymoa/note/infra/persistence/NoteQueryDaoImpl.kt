package com.heymoa.note.infra.persistence

import com.heymoa.note.application.NoteQueryDao
import com.heymoa.note.application.dto.NoteListProjection
import com.heymoa.note.application.dto.NoteParticipantProjection
import com.heymoa.note.application.dto.NoteProjection
import com.heymoa.note.application.dto.NoteRecordingMetricProjection
import com.heymoa.note.application.dto.NoteTimingSnapshot
import com.heymoa.note.application.dto.QNoteParticipantProjection
import com.heymoa.note.application.dto.QNoteProjection
import com.heymoa.note.application.dto.QNoteRecordingMetricProjection
import com.heymoa.note.domain.QNote.Companion.note
import com.heymoa.note.domain.QNoteParticipant.Companion.noteParticipant
import com.heymoa.transcription.domain.QTranscriptionSession.Companion.transcriptionSession
import com.heymoa.transcription.domain.TranscriptionSessionStatus
import com.heymoa.user.domain.QUser.Companion.user
import com.heymoa.workspace.domain.QWorkspaceGuest.Companion.workspaceGuest
import com.querydsl.core.types.dsl.Expressions
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import java.time.Duration

@Repository
class NoteQueryDaoImpl(private val queryFactory: JPAQueryFactory) : NoteQueryDao {
    private val projection = QNoteProjection(
        note.id,
        note.projectId,
        note.title,
        note.createdAt,
        note.updatedAt,
        note.meetingStatus,
        note.meetingStartedById,
        user.name,
        user.email,
        user.image,
    )

    override fun findAllByProjectId(projectId: String): List<NoteListProjection> {
        val notes = queryFactory
            .select(projection)
            .from(note)
            .leftJoin(user).on(user.id.eq(note.meetingStartedById))
            .where(note.projectId.eq(projectId))
            .fetch()
        if (notes.isEmpty()) return emptyList()

        val noteIds = notes.map { it.noteId }
        val metricsByNoteId = findRecordingMetrics(noteIds).groupBy { it.noteId }
        // 노트마다 참여자를 조회하면 목록 하나에 쿼리가 노트 수만큼 나간다. 한 번에 긁어 조립한다.
        val participantsByNoteId = findParticipantsByNoteIds(noteIds).groupBy { it.noteId }
        return notes.map { projection ->
            val metrics = metricsByNoteId[projection.noteId].orEmpty()
            val timingSnapshot = metrics.toTimingSnapshot()
            NoteListProjection(
                noteId = projection.noteId,
                projectId = projection.projectId,
                title = projection.title,
                createdAt = projection.createdAt,
                updatedAt = projection.updatedAt,
                meetingStatus = projection.meetingStatus,
                meetingStartedAt = timingSnapshot.meetingStartedAt,
                lastRecordedAt = metrics.terminalMetrics().mapNotNull { it.startedAt }.maxOrNull(),
                recordedDurationMs = timingSnapshot.recordedDurationMs,
                activeSessionStartedAt = timingSnapshot.activeSessionStartedAt,
                meetingStartedBy = projection.toStarter(),
                participants = participantsByNoteId[projection.noteId].orEmpty().map { it.toInfo() },
            )
        }.sortedWith(LIST_ORDER)
    }

    /**
     * 워크스페이스 멤버 목록이 아니라 `users`와 조인한다. 워크스페이스를 떠난 사람도 그 회의에
     * 있었던 것은 사실이므로, 멤버십으로 거르면 지난 회의의 참여 기록이 조용히 사라진다.
     *
     * **`leftJoin` 둘이다 (APP-490).** 참여 기록의 주인은 계정과 임시 참여자 중 하나이고, 어느
     * 쪽이든 반대쪽 조인은 안 맞는다. `join`이면 임시 참여자가 **에러도 로그도 없이 목록에서
     * 빠진다** — 만들기는 성공하고 화면에만 안 나오는, 사람이 눈으로 봐야만 잡히는 실패다.
     */
    override fun findParticipantsByNoteIds(noteIds: List<String>): List<NoteParticipantProjection> {
        if (noteIds.isEmpty()) return emptyList()
        val displayName = Expressions.stringTemplate("coalesce({0}, {1})", user.name, workspaceGuest.displayName)
        return queryFactory
            .select(
                QNoteParticipantProjection(
                    noteParticipant.id,
                    noteParticipant.noteId,
                    user.id,
                    workspaceGuest.id,
                    user.name,
                    workspaceGuest.displayName,
                    user.email,
                    user.image,
                ),
            )
            .from(noteParticipant)
            .leftJoin(user).on(user.id.eq(noteParticipant.userId))
            .leftJoin(workspaceGuest).on(workspaceGuest.id.eq(noteParticipant.guestId))
            .where(noteParticipant.noteId.`in`(noteIds))
            // 계정 참여자와 임시 참여자가 한 목록에 섞이므로 채워진 쪽 이름으로 정렬한다.
            // user.name 만 쓰면 임시 참여자가 전부 NULL 이라 한 덩어리로 몰린다.
            .orderBy(displayName.asc(), noteParticipant.id.asc())
            .fetch()
    }

    private fun findRecordingMetrics(noteIds: List<String>) = queryFactory
        .select(
            QNoteRecordingMetricProjection(
                transcriptionSession.noteId,
                transcriptionSession.startedAt,
                transcriptionSession.endedAt,
                transcriptionSession.status,
            ),
        )
        .from(transcriptionSession)
        .where(
            transcriptionSession.noteId.`in`(noteIds),
            transcriptionSession.startedAt.isNotNull,
        )
        .fetch()

    override fun findTimingSnapshotByNoteId(noteId: String): NoteTimingSnapshot =
        findRecordingMetrics(listOf(noteId)).toTimingSnapshot()

    private fun List<NoteRecordingMetricProjection>.toTimingSnapshot() = NoteTimingSnapshot(
        meetingStartedAt = mapNotNull { it.startedAt }.minOrNull(),
        recordedDurationMs = terminalMetrics().sumOf { it.recordedDurationMs() },
        activeSessionStartedAt = filter { it.status == TranscriptionSessionStatus.ACTIVE }
            .mapNotNull { it.startedAt }
            .maxOrNull(),
    )

    private fun List<NoteRecordingMetricProjection>.terminalMetrics() = filter {
        it.status == TranscriptionSessionStatus.COMPLETED || it.status == TranscriptionSessionStatus.INTERRUPTED
    }

    private fun NoteRecordingMetricProjection.recordedDurationMs(): Long {
        val started = startedAt ?: return 0
        val ended = endedAt ?: return 0
        return Duration.between(started, ended).toMillis().coerceAtLeast(0)
    }

    companion object {
        /**
         * **기록을 시작한 순서 내림차순.** 회의 목록은 "무엇을 마지막으로 만졌나"가 아니라
         * "언제 열렸나"로 찾는 기록이다. `updatedAt`으로 세우면 제목만 고쳐도 그 노트가 맨 위로
         * 튀어 오른다 — 회의가 열린 순서와 무관한 사건이 순서를 흔든다.
         *
         * 한 번도 기록하지 않은 노트는 시작 시각이 없으므로 만든 시각으로 세운다. `null`을
         * 바닥으로 밀면 방금 만든 노트가 목록 끝에 가라앉아 찾지 못한다.
         *
         * **정렬의 주인은 여기 하나다.** `meetingStartedAt`은 전사 세션에서 조립하는 값이라
         * SQL `order by`로는 세울 수 없어서 DAO의 `orderBy`를 걷어냈다. 두 곳에 순서가 있으면
         * 어느 쪽이 이기는지가 조립 순서에 달린다.
         *
         * ponytail: 프로젝트 단위 전건 조회라 메모리 정렬. 목록에 페이지네이션이 붙으면
         * `min(started_at)` 서브쿼리로 SQL에 내려야 한다.
         */
        private val LIST_ORDER =
            compareByDescending<NoteListProjection> { it.meetingStartedAt ?: it.createdAt }
                .thenByDescending { it.noteId }
    }
}
