package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.EndedMeeting
import com.heymoa.analysis.application.dto.EndedMeetingHeader
import com.heymoa.analysis.application.dto.MeetingAgendaSummaryResult
import com.heymoa.analysis.application.dto.MeetingRelationsResult
import com.heymoa.analysis.application.dto.PriorNote.AgendaReference
import com.heymoa.analysis.application.dto.RelationsCallback
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.note.application.dto.AgendaHeaderProjection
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
            val headers = ended.map { EndedMeetingHeader(it.noteId, it.title, it.startedAt) }
            val agendas = ended.associate { note ->
                note.noteId to note.agendas.mapIndexed { index, agenda ->
                    AgendaHeaderProjection(
                        requireNotNull(agenda.id),
                        agenda.title,
                        agenda.completed,
                        agenda.summary,
                        agenda.origin,
                        index,
                    )
                }
            }
            source.links.mapNotNull { resolveLink(headers, agendas, meeting.noteId, source, it) }.distinct()
        }
    }

    /** 선택한 안건만으로 정본과 같은 ref·시간·순서 규칙을 적용합니다. */
    fun resolveLink(
        meetings: List<EndedMeetingHeader>,
        agendas: Map<String, List<AgendaHeaderProjection>>,
        sourceNoteId: String,
        source: Source,
        link: MeetingRelationsResult.AgendaLink,
    ): Link? {
        fun resolve(noteId: String, id: String?, ref: String?): AgendaHeaderProjection? {
            if ((id == null) == (ref == null)) return null
            val values = agendas[noteId].orEmpty()
            if (id != null) return values.firstOrNull { it.agendaId == id }
            if (noteId != sourceNoteId) return null
            val existingId = source.summary?.sections?.firstOrNull { it.ref == ref }?.agendaId
            return existingId?.let { id -> values.firstOrNull { it.agendaId == id } }
                ?: values.firstOrNull { it.origin == Agenda.Origin(source.requestId, checkNotNull(ref)) }
        }
        val from = resolve(sourceNoteId, link.sourceAgendaId, link.sourceRef) ?: return null
        val to = resolve(link.targetNoteId, link.targetAgendaId, link.targetRef) ?: return null
        if (link.targetNoteId == sourceNoteId) {
            val fromPosition = from.ordinal ?: return null
            val toPosition = to.ordinal ?: return null
            if (toPosition >= fromPosition) return null
        } else {
            val started = meetings.firstOrNull { it.noteId == sourceNoteId }?.startedAt ?: return null
            if (meetings.firstOrNull { it.noteId == link.targetNoteId }?.startedAt?.isBefore(started) !=
                true
            ) {
                return null
            }
        }
        return Link(AgendaReference(sourceNoteId, from.agendaId), AgendaReference(link.targetNoteId, to.agendaId))
    }

    data class Source(
        val requestId: String,
        val links: List<MeetingRelationsResult.AgendaLink>,
        val summary: MeetingAgendaSummaryResult? = null,
    )
}
