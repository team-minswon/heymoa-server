package com.heymoa.note.infra.persistence

import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.infra.persistence.QNoteEntity.Companion.noteEntity
import com.heymoa.transcription.infra.persistence.QTranscriptionSessionEntity.Companion.transcriptionSessionEntity
import com.querydsl.core.types.dsl.DateTimeExpression
import com.querydsl.core.types.dsl.Expressions
import com.querydsl.jpa.JPAExpressions
import java.time.Instant

internal object NoteSortExpressions {
    private val recordedStartedAt: DateTimeExpression<Instant> = Expressions.dateTimeTemplate(
        Instant::class.java,
        "coalesce({0}, {1})",
        noteEntity.meetingStartedAt,
        JPAExpressions.select(transcriptionSessionEntity.startedAt.min())
            .from(transcriptionSessionEntity)
            .where(transcriptionSessionEntity.noteId.eq(noteEntity.id)),
    )

    val startedAt: DateTimeExpression<Instant> = Expressions.dateTimeTemplate(
        Instant::class.java,
        "case when {0} = {1} and {4} is not null then coalesce({2}, {3}) else {3} end",
        noteEntity.meetingStatus,
        MeetingStatus.ENDED,
        noteEntity.businessStartedAt,
        recordedStartedAt,
        noteEntity.meetingStartedAt,
    )

    val sortedAt: DateTimeExpression<Instant> = Expressions.dateTimeTemplate(
        Instant::class.java,
        "coalesce({0}, {1})",
        startedAt,
        noteEntity.createdAt,
    )
}
