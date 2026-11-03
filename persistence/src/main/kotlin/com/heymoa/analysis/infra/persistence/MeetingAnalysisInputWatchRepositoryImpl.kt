package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.application.MeetingAnalysisInputWatchRepository
import com.heymoa.analysis.application.MeetingAnalysisInputWatchRepository.UnrequestedMeeting
import com.heymoa.note.domain.MeetingStatus
import com.querydsl.jpa.JPAExpressions
import com.querydsl.jpa.impl.JPAQueryFactory
import jakarta.persistence.EntityManager
import org.springframework.stereotype.Repository
import java.time.Instant
import com.heymoa.analysis.infra.persistence.QMeetingAnalysisRequestEntity.Companion.meetingAnalysisRequestEntity as request
import com.heymoa.note.infra.persistence.QNoteEntity.Companion.noteEntity as note

@Repository
class MeetingAnalysisInputWatchRepositoryImpl(
    private val queryFactory: JPAQueryFactory,
    private val entityManager: EntityManager,
) : MeetingAnalysisInputWatchRepository {
    override fun findUnrequestedEnded(
        endedAfter: Instant,
        endedBefore: Instant,
        after: UnrequestedMeeting?,
        limit: Int,
    ): List<UnrequestedMeeting> = queryFactory.select(note.id, note.meetingEndedAt)
        .from(note)
        .where(
            note.meetingStatus.eq(MeetingStatus.ENDED),
            note.meetingEndedAt.gt(endedAfter),
            note.meetingEndedAt.lt(endedBefore),
            after?.let {
                note.meetingEndedAt.gt(it.endedAt).or(note.meetingEndedAt.eq(it.endedAt).and(note.id.gt(it.noteId)))
            },
            JPAExpressions.selectOne().from(request).where(request.noteId.eq(note.id)).notExists(),
        )
        .orderBy(note.meetingEndedAt.asc(), note.id.asc())
        .limit(limit.toLong())
        .fetch()
        .map { UnrequestedMeeting(requireNotNull(it.get(note.id)), requireNotNull(it.get(note.meetingEndedAt))) }

    override fun markOverdueReported(noteId: String, now: Instant): Boolean = entityManager.createNativeQuery(
        "INSERT INTO meeting_analysis_input_overdue_reports (note_id, reported_at) " +
            "SELECT n.id, :now FROM notes n WHERE n.id = :noteId ON CONFLICT (note_id) DO NOTHING",
    ).setParameter("noteId", noteId).setParameter("now", now).executeUpdate() == 1
}
