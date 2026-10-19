package com.heymoa.note.infra.persistence

import com.heymoa.note.application.AgendaQueryDao
import com.heymoa.note.application.dto.AgendaHeaderProjection
import com.heymoa.note.domain.Agenda
import com.heymoa.note.infra.persistence.QNoteAgendaEntity.Companion.noteAgendaEntity
import com.querydsl.core.BooleanBuilder
import com.querydsl.jpa.JPAExpressions
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class AgendaQueryDaoImpl(private val query: JPAQueryFactory) : AgendaQueryDao {
    override fun references(
        noteId: String,
        agendaIds: Set<String>,
        origins: Set<Agenda.Origin>,
    ): List<AgendaHeaderProjection> {
        if (agendaIds.isEmpty() && origins.isEmpty()) return emptyList()
        val selected = BooleanBuilder(noteAgendaEntity.id.`in`(agendaIds))
        val earlier = QNoteAgendaEntity("earlierOriginAgenda")
        origins.forEach { origin ->
            selected.or(
                noteAgendaEntity.sourceRequestId.eq(origin.requestId).and(noteAgendaEntity.sourceRef.eq(origin.ref))
                    .and(
                        JPAExpressions.selectOne().from(earlier).where(
                            earlier.noteId.eq(noteId),
                            earlier.sourceRequestId.eq(origin.requestId),
                            earlier.sourceRef.eq(origin.ref),
                            earlier.ordinal.lt(noteAgendaEntity.ordinal).or(
                                earlier.ordinal.eq(noteAgendaEntity.ordinal).and(earlier.id.lt(noteAgendaEntity.id)),
                            ),
                        ).notExists(),
                    ),
            )
        }
        return query.select(row()).from(noteAgendaEntity)
            .where(noteAgendaEntity.noteId.eq(noteId), selected)
            .orderBy(noteAgendaEntity.ordinal.asc(), noteAgendaEntity.id.asc())
            .limit((agendaIds.size + origins.size).toLong()).fetch().map { it.toProjection() }
    }

    private fun row() = QAgendaHeaderRow(
        noteAgendaEntity.id,
        noteAgendaEntity.content,
        noteAgendaEntity.completed,
        noteAgendaEntity.summary,
        noteAgendaEntity.sourceRequestId,
        noteAgendaEntity.sourceRef,
        noteAgendaEntity.ordinal,
    )

    override fun headers(
        noteId: String,
        afterId: String?,
        limit: Int,
        agendaIds: Collection<String>?,
        proposalId: String?,
    ): List<AgendaHeaderProjection> = query
        .select(row())
        .from(noteAgendaEntity)
        .where(
            noteAgendaEntity.noteId.eq(noteId),
            afterId?.let { noteAgendaEntity.id.gt(it) },
            agendaIds?.let { noteAgendaEntity.id.`in`(it) },
            proposalId?.let { noteAgendaEntity.proposalIds.contains(it) },
        )
        .orderBy(noteAgendaEntity.id.asc()).limit(limit.toLong()).fetch().map { it.toProjection() }
}
