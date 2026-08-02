package com.heymoa.note.infra.persistence

import com.heymoa.note.application.NoteQueryDao
import com.heymoa.note.application.dto.MeetingStartedBy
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
    )

    override fun findAllByProjectId(projectId: String): List<NoteListProjection> {
        val notes = queryFactory
            .select(projection)
            .from(note)
            .leftJoin(user).on(user.id.eq(note.meetingStartedById))
            .where(note.projectId.eq(projectId))
            .orderBy(note.createdAt.desc(), note.id.desc())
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
                meetingStartedBy = projection.meetingStartedById?.let { id ->
                    MeetingStartedBy(id, requireNotNull(projection.meetingStartedByName))
                },
                participants = participantsByNoteId[projection.noteId].orEmpty().map { it.toInfo() },
            )
        }
    }

    /**
     * 워크스페이스 멤버 목록이 아니라 `users`와 조인한다. 워크스페이스를 떠난 사람도 그 회의에
     * 있었던 것은 사실이므로, 멤버십으로 거르면 지난 회의의 참여 기록이 조용히 사라진다.
     */
    override fun findParticipantsByNoteIds(noteIds: List<String>): List<NoteParticipantProjection> {
        if (noteIds.isEmpty()) return emptyList()
        return queryFactory
            .select(
                QNoteParticipantProjection(
                    noteParticipant.noteId,
                    user.id,
                    user.name,
                    user.email,
                    user.image,
                ),
            )
            .from(noteParticipant)
            .join(user).on(user.id.eq(noteParticipant.userId))
            .where(noteParticipant.noteId.`in`(noteIds))
            .orderBy(user.name.asc(), user.id.asc())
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
}
