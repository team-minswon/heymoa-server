package com.heymoa.note.infra.persistence

import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.infra.persistence.QNoteEntity.Companion.noteEntity
import com.heymoa.transcription.infra.persistence.QTranscriptionSessionEntity.Companion.transcriptionSessionEntity
import com.querydsl.core.types.dsl.DateTimeExpression
import com.querydsl.core.types.dsl.Expressions
import com.querydsl.jpa.JPAExpressions
import java.time.Instant

/**
 * 노트 목록의 정렬 축을 SQL 로 내린 식. 화면 목록(`NoteQueryDaoImpl`)과 에이전트 회의 목록이 한 벌을 쓴다 —
 * 두 곳에 식이 있으면 한쪽만 고쳐져 같은 회의가 화면과 에이전트에서 다른 순서로 나온다.
 */
internal object NoteSortExpressions {
    /** 롤링 중 구 인스턴스가 시작한 회의는 열이 비어 있다 — 첫 세션 시작 시각으로 채운다. */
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

    /**
     * **기록을 시작한 순서 내림차순, 같으면 `noteEntity.id` 내림차순.** 회의 목록은 "무엇을 마지막으로 만졌나"가
     * 아니라 "언제 열렸나"로 찾는 기록이다. `updatedAt` 으로 세우면 제목만 고쳐도 그 노트가 맨 위로 튀어 오른다.
     *
     * 한 번도 기록하지 않은 노트는 시작 시각이 없으므로 만든 시각으로 세운다. `null` 을 바닥으로 밀면
     * 방금 만든 노트가 목록 끝에 가라앉아 찾지 못한다.
     */
    val sortedAt: DateTimeExpression<Instant> = Expressions.dateTimeTemplate(
        Instant::class.java,
        "coalesce({0}, {1})",
        startedAt,
        noteEntity.createdAt,
    )
}
