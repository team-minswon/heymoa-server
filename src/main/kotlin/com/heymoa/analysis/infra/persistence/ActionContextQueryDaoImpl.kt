package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.application.ActionContextQueryDao
import com.heymoa.analysis.application.dto.ActionContextSegment
import com.heymoa.analysis.application.dto.QActionContextSegment
import com.heymoa.diarization.domain.QSegmentSpeakerAssignment.Companion.segmentSpeakerAssignment
import com.heymoa.diarization.domain.QSpeakerAssignment.Companion.speakerAssignment
import com.heymoa.note.domain.QNoteParticipant.Companion.noteParticipant
import com.heymoa.transcription.domain.QTranscriptSegment.Companion.transcriptSegment
import com.heymoa.user.domain.QUser.Companion.user
import com.heymoa.workspace.domain.QWorkspaceGuest.Companion.workspaceGuest
import com.querydsl.core.BooleanBuilder
import com.querydsl.core.types.dsl.CaseBuilder
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class ActionContextQueryDaoImpl(private val query: JPAQueryFactory) : ActionContextQueryDao {
    private val participant = CaseBuilder().`when`(segmentSpeakerAssignment.id.isNotNull)
        .then(segmentSpeakerAssignment.participantId).otherwise(speakerAssignment.participantId)

    override fun citations(noteId: String, ids: Set<String>, maxCharacters: Int): List<ActionContextSegment> {
        if (ids.isEmpty()) return emptyList()
        return select(noteId, maxCharacters).where(transcriptSegment.id.`in`(ids))
            .orderBy(transcriptSegment.sequence.asc()).limit(ids.size.toLong()).fetch()
    }

    override fun surrounding(
        noteId: String,
        direct: List<ActionContextSegment>,
        distance: Int,
        limit: Int,
        maxCharacters: Int,
    ): List<ActionContextSegment> {
        if (distance == 0 || direct.isEmpty()) return emptyList()
        val ranges = BooleanBuilder()
        direct.forEach {
            val upper = if (it.sequence > Long.MAX_VALUE - distance) Long.MAX_VALUE else it.sequence + distance
            ranges.or(transcriptSegment.sequence.between((it.sequence - distance).coerceAtLeast(1), upper))
        }
        return select(noteId, maxCharacters)
            .where(ranges, transcriptSegment.id.notIn(direct.map { it.segmentId }))
            .orderBy(transcriptSegment.sequence.asc()).limit(limit.toLong()).fetch()
    }

    private fun select(noteId: String, maxCharacters: Int) = query.select(
        QActionContextSegment(
            transcriptSegment.id,
            transcriptSegment.sequence,
            // 최대 길이보다 한 글자 더 읽어 원문 잘림을 성공으로 내보내지 않습니다.
            transcriptSegment.text.substring(0, maxCharacters + 1),
            transcriptSegment.speakerLabel,
            segmentSpeakerAssignment.id.isNotNull.or(speakerAssignment.id.isNotNull),
            participant,
            noteParticipant.noteId,
            noteParticipant.userId,
            user.name.coalesce(workspaceGuest.displayName),
        ),
    ).from(transcriptSegment)
        .leftJoin(segmentSpeakerAssignment).on(
            segmentSpeakerAssignment.segmentId.eq(transcriptSegment.id),
            segmentSpeakerAssignment.noteId.eq(transcriptSegment.noteId),
        )
        .leftJoin(speakerAssignment).on(
            speakerAssignment.noteId.eq(transcriptSegment.noteId),
            speakerAssignment.speakerLabel.eq(transcriptSegment.speakerLabel),
        )
        .leftJoin(noteParticipant).on(noteParticipant.id.eq(participant))
        .leftJoin(user).on(user.id.eq(noteParticipant.userId))
        .leftJoin(workspaceGuest).on(workspaceGuest.id.eq(noteParticipant.guestId))
        .where(transcriptSegment.noteId.eq(noteId))
}
