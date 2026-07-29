package com.heymoa.note.infra.persistence

import com.heymoa.note.application.NoteQueryDao
import com.heymoa.note.application.dto.MeetingStartedBy
import com.heymoa.note.application.dto.NoteListProjection
import com.heymoa.note.application.dto.NoteProjection
import com.heymoa.note.application.dto.NoteRecordingMetricProjection
import com.heymoa.note.application.dto.NoteTimingSnapshot
import com.heymoa.note.application.dto.QNoteProjection
import com.heymoa.note.application.dto.QNoteRecordingMetricProjection
import com.heymoa.note.domain.QNote.Companion.note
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

        val metricsByNoteId = findRecordingMetrics(notes.map { it.noteId }).groupBy { it.noteId }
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
            )
        }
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
