package com.heymoa.project.application

import com.heymoa.analysis.application.EndedMeetingQueryDao
import com.heymoa.analysis.application.MeetingAnalysisRequestRepository
import com.heymoa.analysis.application.MeetingRelationsResultReader
import com.heymoa.analysis.application.MeetingSummaryReader
import com.heymoa.analysis.application.ReadMeetingAgendaLinksHandler
import com.heymoa.analysis.application.dto.EndedMeeting
import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.note.application.AgendaRepository
import com.heymoa.project.application.dto.NoteDeletionReconnectionInput
import com.heymoa.project.application.dto.NoteDeletionReconnectionResult
import com.heymoa.project.application.dto.ProjectMeetingLinks
import com.heymoa.shared.domain.ProposalCloseReason
import org.springframework.stereotype.Component

@Component
class ReadNoteDeletionReconnectionsHandler(
    private val requests: MeetingAnalysisRequestRepository,
    private val codec: NoteDeletionReconnectionCodec,
    private val meetings: EndedMeetingQueryDao,
    private val relations: MeetingRelationsResultReader,
    private val summaries: MeetingSummaryReader,
    private val agendaLinks: ReadMeetingAgendaLinksHandler,
    private val agendas: AgendaRepository,
) {
    fun apply(projectId: String, original: ProjectMeetingLinks, ended: List<EndedMeeting>): ProjectMeetingLinks =
        apply(projectId, original, ended, singleAgendaPredecessor = false)

    fun applyToPriorAgendas(
        projectId: String,
        original: ProjectMeetingLinks,
        prior: List<EndedMeeting>,
    ): ProjectMeetingLinks = apply(projectId, original, prior, singleAgendaPredecessor = true)

    private fun apply(
        projectId: String,
        original: ProjectMeetingLinks,
        ended: List<EndedMeeting>,
        singleAgendaPredecessor: Boolean,
    ): ProjectMeetingLinks {
        val accepted = acceptedReconnections(projectId)
        if (accepted.isEmpty()) return original
        val alive = ended.associateBy { it.noteId }
        val outsideAgendas = if (singleAgendaPredecessor) outsideAgendaIds(accepted, alive) else emptyMap()
        fun acceptsOutsideTarget(link: NoteDeletionReconnectionResult.AgendaLink) = singleAgendaPredecessor &&
            link.target.noteId !in alive &&
            link.target.agendaId in outsideAgendas[link.target.noteId].orEmpty()
        val reconnected = accepted.fold(original) { current, reconnection ->
            applyReconnection(current, reconnection, ended, alive, ::acceptsOutsideTarget)
        }
        return keepVisible(reconnected, original.notes.map { it.noteId }.toSet(), singleAgendaPredecessor)
    }

    private fun acceptedReconnections(projectId: String): List<Reconnection> =
        requests.findReconnections(projectId).mapNotNull { request ->
            val body = request.callbackBody ?: return@mapNotNull null
            val result = codec.readResult(body)
            if (result.status != NoteDeletionReconnectionResult.Status.SUCCEEDED) return@mapNotNull null
            Reconnection(request, codec.readInput(request.requestBody), result)
        }

    private fun outsideAgendaIds(
        accepted: List<Reconnection>,
        alive: Map<String, EndedMeeting>,
    ): Map<String, Set<String>> = accepted.flatMap { it.result.groups.flatMap { group -> group.agendaLinks } }
        .filter { it.source.noteId in alive && it.target.noteId !in alive }
        .map { it.target.noteId }.distinct().associateWith { noteId ->
            agendas.findAllByNoteId(noteId).mapNotNull { it.id }.toSet()
        }

    private fun applyReconnection(
        start: ProjectMeetingLinks,
        reconnection: Reconnection,
        ended: List<EndedMeeting>,
        alive: Map<String, EndedMeeting>,
        acceptsOutsideTarget: (NoteDeletionReconnectionResult.AgendaLink) -> Boolean,
    ): ProjectMeetingLinks {
        var current = start
        val additions = reconnection.result.groups.map { answer ->
            val (next, added) = applyGroup(current, reconnection, answer, ended, alive, acceptsOutsideTarget)
            current = next
            added
        }
        return current.copy(
            meetingLinks = (current.meetingLinks + additions.flatMap { it.meetingLinks }).distinct(),
            conflicts = (current.conflicts + additions.flatMap { it.conflicts }).distinct(),
            agendaLinks = (current.agendaLinks + additions.flatMap { it.agendaLinks }).distinct(),
        )
    }

    private fun applyGroup(
        current: ProjectMeetingLinks,
        reconnection: Reconnection,
        answer: NoteDeletionReconnectionResult.Group,
        ended: List<EndedMeeting>,
        alive: Map<String, EndedMeeting>,
        acceptsOutsideTarget: (NoteDeletionReconnectionResult.AgendaLink) -> Boolean,
    ): Pair<ProjectMeetingLinks, Additions> {
        val (request, input) = reconnection
        val facts = input.meetings.associateBy { it.noteId }
        val group = input.groups.single { it.groupId == answer.groupId }
        val renewedRelations = renewedRelationSources(request, group)
        val renewedMeetings = renewedRelations.keys
        val summarySources = summarySources(group)
        val renewedAgendas = renewedMeetings + summarySources.filterValues {
            requests.findById(it)?.isNotOlderThan(request) == true
        }.keys
        val replacedAgendas = renewedRelations.filter { (noteId, source) ->
            val summary = summarySources[noteId]?.let(requests::findById)
            summary == null || (
                source.requestId != summary.id &&
                    requests.findById(source.requestId)?.isNotOlderThan(summary) == true
                )
        }
        val withReplacedAgendas = if (replacedAgendas.isEmpty()) {
            current
        } else {
            current.copy(
                agendaLinks = current.agendaLinks.filterNot { it.source.noteId in replacedAgendas } +
                    agendaLinks.readRelations(ended, replacedAgendas).map(ProjectMeetingLinks.AgendaLink::of),
            )
        }
        fun endpoint(ref: NoteDeletionReconnectionResult.Reference): ProjectMeetingLinks.Endpoint {
            val proposal = facts.getValue(ref.noteId).proposals.single {
                it.proposalId == ref.proposalId && it.revision == ref.revision
            }
            return ProjectMeetingLinks.Endpoint(
                ref.noteId,
                ref.proposalId,
                ref.revision,
                proposal.kind,
                proposal.content,
            )
        }
        fun isOpenHead(ref: NoteDeletionReconnectionResult.Reference) = alive[ref.noteId]?.heads.orEmpty().any {
            it.key.proposalId == ref.proposalId && it.closeReason != ProposalCloseReason.RETRACTED
        }
        fun links(items: List<NoteDeletionReconnectionResult.Link>) = items.filter {
            it.source.noteId !in renewedMeetings && isOpenHead(it.source) && isOpenHead(it.target)
        }.map {
            ProjectMeetingLinks.MeetingLink(
                it.kind,
                it.reason,
                it.evidenceSequences,
                endpoint(it.source),
                endpoint(it.target),
            )
        }
        fun hasAgenda(noteId: String, agendaId: String) = alive[noteId]?.agendas.orEmpty().any { it.id == agendaId }
        val added = Additions(
            meetingLinks = links(answer.meetingLinks),
            conflicts = links(answer.conflicts),
            agendaLinks = answer.agendaLinks.filter { link ->
                link.source.noteId !in renewedAgendas &&
                    hasAgenda(link.source.noteId, link.source.agendaId) &&
                    (hasAgenda(link.target.noteId, link.target.agendaId) || acceptsOutsideTarget(link))
            }.map {
                ProjectMeetingLinks.AgendaLink(
                    ProjectMeetingLinks.AgendaEnd(it.source.noteId, it.source.agendaId),
                    ProjectMeetingLinks.AgendaEnd(it.target.noteId, it.target.agendaId),
                )
            },
        )
        fun replacedByGroup(link: ProjectMeetingLinks.MeetingLink): Boolean = link.source.noteId !in renewedMeetings &&
            input.coversProposal(group.successors, link.source.noteId, link.source.proposalId) &&
            input.coversProposal(group.predecessors, link.target.noteId, link.target.proposalId)
        val agendaSources = agendaEnds(group.successors.filterNot { it.noteId in renewedAgendas })
        val agendaTargets = agendaEnds(group.predecessors)
        val remaining = withReplacedAgendas.copy(
            meetingLinks = withReplacedAgendas.meetingLinks.filterNot(::replacedByGroup),
            conflicts = withReplacedAgendas.conflicts.filterNot(::replacedByGroup),
            agendaLinks = withReplacedAgendas.agendaLinks.filterNot {
                it.source in agendaSources && it.target in agendaTargets
            },
        )
        return remaining to added
    }

    private fun renewedRelationSources(
        request: MeetingAnalysisRequest,
        group: NoteDeletionReconnectionInput.Group,
    ): Map<String, ReadMeetingAgendaLinksHandler.Source> = group.successors.mapNotNull { scope ->
        val source = meetings.findLinkCallbacks(listOf(scope.noteId)).firstNotNullOfOrNull { callback ->
            relations.relations(callback.body)?.let { callback.requestId to it }
        } ?: return@mapNotNull null
        if (requests.findById(source.first)?.isNotOlderThan(request) != true) return@mapNotNull null
        scope.noteId to ReadMeetingAgendaLinksHandler.Source(source.first, source.second.agendaLinks)
    }.toMap()

    private fun summarySources(group: NoteDeletionReconnectionInput.Group): Map<String, String> =
        group.successors.mapNotNull { scope ->
            meetings.findSummaryCallbacks(listOf(scope.noteId)).firstNotNullOfOrNull { callback ->
                val summary = summaries.summary(callback.body)
                callback.requestId.takeIf {
                    summary?.status == MeetingRegionStatus.SUCCEEDED && summary.agenda?.agendaLinks != null
                }
            }?.let { scope.noteId to it }
        }.toMap()

    private fun agendaEnds(scopes: List<NoteDeletionReconnectionInput.Scope>): Set<ProjectMeetingLinks.AgendaEnd> =
        scopes.flatMap { scope -> scope.agendaIds.map { ProjectMeetingLinks.AgendaEnd(scope.noteId, it) } }.toSet()

    private fun keepVisible(
        links: ProjectMeetingLinks,
        visible: Set<String>,
        singleAgendaPredecessor: Boolean,
    ): ProjectMeetingLinks {
        fun shown(link: ProjectMeetingLinks.MeetingLink) =
            link.source.noteId in visible && (link.target.noteId == null || link.target.noteId in visible)
        return links.copy(
            meetingLinks = links.meetingLinks.filter(::shown),
            conflicts = links.conflicts.filter(::shown),
            agendaLinks = links.agendaLinks.groupBy { it.source }.values
                .filter { !singleAgendaPredecessor || it.map { link -> link.target }.distinct().size == 1 }
                .flatten().filter { it.source.noteId in visible && it.target.noteId in visible },
        )
    }

    private data class Reconnection(
        val request: MeetingAnalysisRequest,
        val input: NoteDeletionReconnectionInput,
        val result: NoteDeletionReconnectionResult,
    )

    private data class Additions(
        val meetingLinks: List<ProjectMeetingLinks.MeetingLink>,
        val conflicts: List<ProjectMeetingLinks.MeetingLink>,
        val agendaLinks: List<ProjectMeetingLinks.AgendaLink>,
    )
}
