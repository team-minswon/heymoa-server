package com.heymoa.note.infra.persistence

import com.heymoa.note.application.NoteQueryDao
import com.heymoa.note.application.dto.NoteListCursor
import com.heymoa.note.application.dto.NoteListPage
import com.heymoa.note.application.dto.NoteListProjection
import com.heymoa.note.application.dto.NoteParticipantProjection
import com.heymoa.note.application.dto.NoteTimingSnapshot
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.infra.persistence.QNoteEntity.Companion.noteEntity
import com.heymoa.note.infra.persistence.QNoteParticipantEntity.Companion.noteParticipantEntity
import com.heymoa.shared.domain.TranscriptionSessionStatus
import com.heymoa.transcription.domain.MeetingAxis
import com.heymoa.transcription.infra.persistence.QTranscriptionSessionEntity.Companion.transcriptionSessionEntity
import com.heymoa.workspace.infra.persistence.MemberNameExpressions
import com.querydsl.core.types.dsl.BooleanExpression
import com.querydsl.core.types.dsl.Expressions
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import java.time.Instant
import com.heymoa.project.infra.persistence.QProjectEntity.Companion.projectEntity as project
import com.heymoa.user.infra.persistence.QUserEntity.Companion.userEntity as user
import com.heymoa.workspace.infra.persistence.QWorkspaceGuestEntity.Companion.workspaceGuestEntity as workspaceGuest
import com.heymoa.workspace.infra.persistence.QWorkspaceMemberEntity.Companion.workspaceMemberEntity as workspaceMember

@Repository
class NoteQueryDaoImpl(private val queryFactory: JPAQueryFactory) : NoteQueryDao {
    private val sortedAt = NoteSortExpressions.sortedAt

    private val projection = QNoteRow(
        noteEntity.id,
        noteEntity.projectId,
        project.name,
        noteEntity.title,
        noteEntity.createdAt,
        noteEntity.updatedAt,
        noteEntity.meetingStatus,
        NoteSortExpressions.startedAt,
        noteEntity.meetingStartedById,
        MemberNameExpressions.effective(workspaceMember, user.name),
        user.email,
        user.image,
        sortedAt,
    )

    override fun findPageByProjectId(
        projectId: String,
        limit: Int?,
        after: NoteListCursor?,
        meetingStatus: MeetingStatus?,
    ): NoteListPage = findPageWhere(noteEntity.projectId.eq(projectId), limit, after, meetingStatus)

    override fun findPageByWorkspaceId(
        workspaceId: String,
        limit: Int?,
        after: NoteListCursor?,
        meetingStatus: MeetingStatus?,
    ): NoteListPage = findPageWhere(project.workspaceId.eq(workspaceId), limit, after, meetingStatus)

    private fun findPageWhere(
        condition: BooleanExpression,
        limit: Int?,
        after: NoteListCursor?,
        meetingStatus: MeetingStatus?,
    ): NoteListPage {
        val query = queryFactory
            .select(projection)
            .from(noteEntity)
            .join(project).on(project.id.eq(noteEntity.projectId))
            .leftJoin(user).on(user.id.eq(noteEntity.meetingStartedById))
            .leftJoin(workspaceMember)
            .on(workspaceMember.userId.eq(user.id).and(workspaceMember.workspaceId.eq(project.workspaceId)))
            .where(condition, olderThan(after), meetingStatus?.let { noteEntity.meetingStatus.eq(it) })
            .orderBy(sortedAt.desc(), noteEntity.id.desc())
        if (limit != null) query.limit(limit + 1L)
        val fetched = query.fetch()
        val hasMore = limit != null && fetched.size > limit
        val notes = if (hasMore) fetched.take(limit!!) else fetched
        if (notes.isEmpty()) return NoteListPage(emptyList(), false, null)

        val noteIds = notes.map { it.noteId }
        val metricsByNoteId = findRecordingMetrics(noteIds).groupBy { it.noteId }
        val participantsByNoteId = findParticipantsByNoteIds(noteIds).groupBy { it.noteId }
        return assemblePage(notes, hasMore, limit, metricsByNoteId, participantsByNoteId)
    }

    fun assemblePage(
        rows: List<NoteRow>,
        hasMore: Boolean,
        limit: Int?,
        metricsByNoteId: Map<String, List<NoteRecordingMetricRow>>,
        participantsByNoteId: Map<String, List<NoteParticipantProjection>>,
    ): NoteListPage {
        val assembled = rows.map { projection ->
            val metrics = metricsByNoteId[projection.noteId].orEmpty()
            val timingSnapshot = metrics.toTimingSnapshot()
            NoteListProjection(
                noteId = projection.noteId,
                projectId = projection.projectId,
                projectName = projection.projectName,
                title = projection.title,
                createdAt = projection.createdAt,
                updatedAt = projection.updatedAt,
                meetingStatus = projection.meetingStatus,
                meetingStartedAt = projection.meetingStartedAt ?: timingSnapshot.meetingStartedAt,
                lastRecordedAt = metrics.terminalMetrics().mapNotNull { it.startedAt }.maxOrNull(),
                recordedDurationMs = timingSnapshot.recordedDurationMs,
                activeSessionStartedAt = timingSnapshot.activeSessionStartedAt,
                pausedAt = if (projection.meetingStatus == MeetingStatus.PAUSED) {
                    metrics.maxByOrNull { requireNotNull(it.startedAt) }?.endedAt
                } else {
                    null
                },
                meetingStartedBy = projection.toStarter(),
                participants = participantsByNoteId[projection.noteId].orEmpty().map { it.toInfo() },
            )
        }
        val nextCursor = if (hasMore) rows.last().let { NoteListCursor(it.sortedAt, it.noteId) } else null
        return NoteListPage(if (limit == null) assembled.sortedWith(LIST_ORDER) else assembled, hasMore, nextCursor)
    }

    private fun olderThan(after: NoteListCursor?): BooleanExpression? {
        if (after == null) return null
        return sortedAt.lt(after.sortedAt).or(sortedAt.eq(after.sortedAt).and(noteEntity.id.lt(after.noteId)))
    }

    override fun findParticipantsByNoteIds(
        noteIds: List<String>,
        participantIds: Collection<String>?,
    ): List<NoteParticipantProjection> {
        if (noteIds.isEmpty()) return emptyList()
        val userName = MemberNameExpressions.effective(workspaceMember, user.name)
        val displayName = MemberNameExpressions.orGuest(workspaceMember, user.name, workspaceGuest.displayName)
        return queryFactory
            .select(
                QNoteParticipantRow(
                    noteParticipantEntity.id,
                    noteParticipantEntity.noteId,
                    user.id,
                    workspaceGuest.id,
                    userName,
                    workspaceGuest.displayName,
                    user.email,
                    user.image,
                ),
            )
            .from(noteParticipantEntity)
            .leftJoin(user).on(user.id.eq(noteParticipantEntity.userId))
            .leftJoin(workspaceGuest).on(workspaceGuest.id.eq(noteParticipantEntity.guestId))
            .join(noteEntity).on(noteEntity.id.eq(noteParticipantEntity.noteId))
            .join(project).on(project.id.eq(noteEntity.projectId))
            .leftJoin(workspaceMember)
            .on(workspaceMember.userId.eq(user.id).and(workspaceMember.workspaceId.eq(project.workspaceId)))
            .where(
                noteParticipantEntity.noteId.`in`(noteIds),
                participantIds?.let {
                    noteParticipantEntity.id.`in`(it)
                },
            )
            .orderBy(displayName.asc(), noteParticipantEntity.id.asc())
            .fetch()
            .map { it.toProjection() }
    }

    private fun findRecordingMetrics(noteIds: List<String>) = queryFactory
        .select(
            QNoteRecordingMetricRow(
                transcriptionSessionEntity.noteId,
                transcriptionSessionEntity.startedAt,
                transcriptionSessionEntity.endedAt,
                transcriptionSessionEntity.status,
                transcriptionSessionEntity.captureSpanSamples,
                transcriptionSessionEntity.sampleRate,
                transcriptionSessionEntity.endReason,
                transcriptionSessionEntity.leaseUntil,
                transcriptionSessionEntity.noteOffsetMs,
            ),
        )
        .from(transcriptionSessionEntity)
        .where(
            transcriptionSessionEntity.noteId.`in`(noteIds),
            transcriptionSessionEntity.startedAt.isNotNull,
        )
        .fetch()

    override fun findTimingSnapshotByNoteId(noteId: String): NoteTimingSnapshot =
        findRecordingMetrics(listOf(noteId)).toTimingSnapshot()

    override fun findTimingSnapshotsByNoteIds(noteIds: List<String>): Map<String, NoteTimingSnapshot> {
        if (noteIds.isEmpty()) return emptyMap()
        return findRecordingMetrics(noteIds).groupBy {
            it.noteId
        }.mapValues { (_, metrics) -> metrics.toTimingSnapshot() }
    }

    private fun List<NoteRecordingMetricRow>.toTimingSnapshot() = NoteTimingSnapshot(
        meetingStartedAt = mapNotNull { it.startedAt }.minOrNull(),
        recordedDurationMs = MeetingAxis.lengthMs(mapNotNull { it.axisSpan() }),
        activeSessionStartedAt = filter { it.status == TranscriptionSessionStatus.ACTIVE }
            .mapNotNull { it.startedAt }
            .maxOrNull(),
        lastRecordedEndedAt = maxByOrNull { requireNotNull(it.startedAt) }?.endedAt,
    )

    private fun List<NoteRecordingMetricRow>.terminalMetrics() = filter {
        it.status == TranscriptionSessionStatus.COMPLETED || it.status == TranscriptionSessionStatus.INTERRUPTED
    }

    private fun NoteRecordingMetricRow.axisSpan() = startedAt?.let {
        MeetingAxis.SessionSpan(noteOffsetMs ?: 0, it, endedAt, captureSpanSamples, sampleRate, endReason, leaseUntil)
    }

    private companion object {
        val LIST_ORDER = compareByDescending<NoteListProjection> { it.meetingStartedAt ?: it.createdAt }
            .thenByDescending { it.noteId }
    }
}
