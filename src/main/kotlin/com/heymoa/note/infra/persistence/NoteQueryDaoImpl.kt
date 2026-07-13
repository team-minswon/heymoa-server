package com.heymoa.note.infra.persistence

import com.heymoa.note.application.NoteQueryDao
import com.heymoa.note.application.dto.NoteProjection
import com.heymoa.note.application.dto.QNoteProjection
import com.heymoa.note.domain.QNote.Companion.note
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class NoteQueryDaoImpl(private val queryFactory: JPAQueryFactory) : NoteQueryDao {
    private val projection = QNoteProjection(
        note.id,
        note.projectId,
        note.title,
        note.createdAt,
        note.updatedAt,
    )

    override fun findAllByProjectId(projectId: String): List<NoteProjection> = queryFactory
        .select(projection)
        .from(note)
        .where(note.projectId.eq(projectId))
        .orderBy(note.createdAt.desc(), note.id.desc())
        .fetch()
}
