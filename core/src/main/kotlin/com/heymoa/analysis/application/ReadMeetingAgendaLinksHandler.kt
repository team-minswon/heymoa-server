package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.EndedMeeting
import com.heymoa.analysis.application.dto.MeetingAgendaSummaryResult
import com.heymoa.analysis.application.dto.MeetingRelationsResult
import com.heymoa.analysis.application.dto.PriorNote.AgendaReference
import com.heymoa.analysis.application.dto.RelationsCallback
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.note.domain.Agenda
import org.springframework.stereotype.Component

/** SUMMARY 연결이 있으면 빈 목록도 정본입니다. 그 칸이 없는 옛 결과만 RELATIONS 연결로 읽습니다. */
@Component
class ReadMeetingAgendaLinksHandler(
    private val meetings: EndedMeetingQueryDao,
    private val summaries: MeetingSummaryReader,
    private val relations: MeetingRelationsResultReader,
) {
    data class Link(val source: AgendaReference, val target: AgendaReference)

    fun read(ended: List<EndedMeeting>): List<Link> {
        if (ended.isEmpty()) return emptyList()
        val relationSources = meetings.findRelationsCallbacks(ended.map { it.noteId }).groupBy { it.noteId }
            .mapNotNull { (noteId, callbacks) ->
                callbacks.firstNotNullOfOrNull { callback ->
                    relations.relations(callback.body)?.let { noteId to Source(callback.requestId, it.agendaLinks) }
                }
            }.toMap()
        return read(ended, relationSources)
    }

    /** 프로젝트 연결 조회가 이미 읽은 RELATIONS를 재사용합니다. */
    fun read(
        ended: List<EndedMeeting>,
        relationSources: Map<String, Source>,
        sourceNoteIds: Set<String>? = null,
    ): List<Link> {
        if (ended.isEmpty()) return emptyList()
        val callbacks = meetings.findSummaryCallbacks(sourceNoteIds ?: ended.map { it.noteId }).groupBy { it.noteId }
        return resolve(ended, relationSources, sourceNoteIds, callbacks)
    }

    /** 삭제 후 새 RELATIONS 성공이 대체한 source는 그 결과만 읽어 이전 SUMMARY를 되살리지 않습니다. */
    fun readRelations(ended: List<EndedMeeting>, relationSources: Map<String, Source>): List<Link> =
        resolve(ended, relationSources, relationSources.keys, emptyMap())

    private fun resolve(
        ended: List<EndedMeeting>,
        relationSources: Map<String, Source>,
        sourceNoteIds: Set<String>?,
        summaryCallbacks: Map<String, List<RelationsCallback>>,
    ): List<Link> {
        val ids = ended.map { it.noteId }
        val byNote = ended.associateBy { it.noteId }
        val position = ids.withIndex().associate { it.value to it.index }
        return ended.flatMap { meeting ->
            if (sourceNoteIds != null && meeting.noteId !in sourceNoteIds) return@flatMap emptyList()
            val summary = summaryCallbacks[meeting.noteId].orEmpty().firstNotNullOfOrNull { callback ->
                summaries.summary(callback.body)?.takeIf { it.status == MeetingRegionStatus.SUCCEEDED }
                    ?.agenda?.let { callback.requestId to it }
            }
            val source = if (summary?.second?.agendaLinks != null) {
                Source(summary.first, checkNotNull(summary.second.agendaLinks), summary.second)
            } else {
                relationSources[meeting.noteId]
            } ?: return@flatMap emptyList()
            fun resolve(noteId: String, id: String?, ref: String?): Agenda? {
                if ((id == null) == (ref == null)) return null
                val agendas = byNote[noteId]?.agendas.orEmpty()
                if (id != null) return agendas.firstOrNull { it.id == id }
                if (noteId != meeting.noteId) return null
                val existingId = source.summary?.sections?.firstOrNull { it.ref == ref }?.agendaId
                return existingId?.let { id -> agendas.firstOrNull { it.id == id } }
                    ?: agendas.firstOrNull { it.origin == Agenda.Origin(source.requestId, checkNotNull(ref)) }
            }
            source.links.mapNotNull { link ->
                val from = resolve(meeting.noteId, link.sourceAgendaId, link.sourceRef) ?: return@mapNotNull null
                val to = resolve(link.targetNoteId, link.targetAgendaId, link.targetRef) ?: return@mapNotNull null
                if (link.targetNoteId == meeting.noteId) {
                    if (meeting.agendas.indexOf(to) >= meeting.agendas.indexOf(from)) return@mapNotNull null
                } else if ((position[link.targetNoteId] ?: -1) <= position.getValue(meeting.noteId) ||
                    byNote[link.targetNoteId]?.startedAt?.isBefore(meeting.startedAt) != true
                ) {
                    return@mapNotNull null
                }
                Link(
                    AgendaReference(meeting.noteId, requireNotNull(from.id)),
                    AgendaReference(link.targetNoteId, requireNotNull(to.id)),
                )
            }.distinct()
        }
    }

    data class Source(
        val requestId: String,
        val links: List<MeetingRelationsResult.AgendaLink>,
        val summary: MeetingAgendaSummaryResult? = null,
    )
}
