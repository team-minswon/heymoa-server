package com.heymoa.project.application

import com.heymoa.analysis.application.EndedMeetingQueryDao
import com.heymoa.analysis.application.MeetingAnalysisRequestRepository
import com.heymoa.analysis.application.MeetingRelationsResultReader
import com.heymoa.analysis.application.MeetingSummaryReader
import com.heymoa.analysis.application.ReadMeetingAgendaLinksHandler
import com.heymoa.analysis.application.dto.EndedMeeting
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.note.application.AgendaRepository
import com.heymoa.project.application.dto.NoteDeletionReconnectionResult
import com.heymoa.project.application.dto.ProjectMeetingLinks
import com.heymoa.shared.domain.ProposalCloseReason
import org.springframework.stereotype.Component

/** 일반 결과를 덮어쓰지 않고, 성공한 전용 결과의 명시된 그룹 범위만 읽기에서 교체합니다. */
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
    fun apply(
        projectId: String,
        original: ProjectMeetingLinks,
        ended: List<EndedMeeting>,
        singleAgendaPredecessor: Boolean = false,
    ): ProjectMeetingLinks {
        var current = original
        val accepted = requests.findReconnections(projectId).mapNotNull { request ->
            val body = request.callbackBody ?: return@mapNotNull null
            val result = codec.readResult(body)
            if (result.status != NoteDeletionReconnectionResult.Status.SUCCEEDED) return@mapNotNull null
            Triple(request, codec.readInput(request.requestBody), result)
        }
        if (accepted.isEmpty()) return original
        val visible = original.notes.map { it.noteId }.toSet()
        val alive = ended.associateBy { it.noteId }
        val outsideAgendas = if (singleAgendaPredecessor) {
            accepted.flatMap { (_, _, result) -> result.groups.flatMap { it.agendaLinks } }
                .filter { it.source.noteId in alive && it.target.noteId !in alive }
                .map { it.target.noteId }.distinct().associateWith { noteId ->
                    agendas.findAllByNoteId(noteId).mapNotNull { it.id }.toSet()
                }
        } else {
            emptyMap()
        }
        accepted.forEach { (request, input, result) ->
            val facts = input.meetings.associateBy { it.noteId }
            val addedMeetings = mutableListOf<ProjectMeetingLinks.MeetingLink>()
            val addedConflicts = mutableListOf<ProjectMeetingLinks.MeetingLink>()
            val addedAgendas = mutableListOf<ProjectMeetingLinks.AgendaLink>()
            result.groups.forEach { answer ->
                val group = input.groups.single { it.groupId == answer.groupId }
                // 적용 때 입력 판을 검증했습니다. 그 뒤 다른 후보가 삭제되어도 생존 끝점의 수락된 연결은 보존합니다.
                val renewedRelations = group.successors.mapNotNull { scope ->
                    val source = meetings.findLinkCallbacks(listOf(scope.noteId)).firstNotNullOfOrNull { callback ->
                        relations.relations(callback.body)?.let { callback.requestId to it }
                    } ?: return@mapNotNull null
                    if (requests.findById(source.first)?.isNotOlderThan(request) != true) return@mapNotNull null
                    scope.noteId to ReadMeetingAgendaLinksHandler.Source(source.first, source.second.agendaLinks)
                }.toMap()
                val renewedMeetings = renewedRelations.keys
                val summarySources = group.successors.mapNotNull { scope ->
                    meetings.findSummaryCallbacks(listOf(scope.noteId)).firstNotNullOfOrNull { callback ->
                        val summary = summaries.summary(callback.body)
                        callback.requestId.takeIf {
                            summary?.status == MeetingRegionStatus.SUCCEEDED && summary.agenda?.agendaLinks != null
                        }
                    }?.let { scope.noteId to it }
                }.toMap()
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
                if (replacedAgendas.isNotEmpty()) {
                    current = current.copy(
                        agendaLinks = current.agendaLinks.filterNot { it.source.noteId in replacedAgendas } +
                            agendaLinks.readRelations(ended, replacedAgendas).map {
                                ProjectMeetingLinks.AgendaLink(
                                    ProjectMeetingLinks.AgendaEnd(it.source.noteId, it.source.agendaId),
                                    ProjectMeetingLinks.AgendaEnd(it.target.noteId, it.target.agendaId),
                                )
                            },
                    )
                }
                fun scoped(link: ProjectMeetingLinks.MeetingLink): Boolean =
                    link.source.noteId !in renewedMeetings && group.successors.any { scope ->
                        scope.noteId == link.source.noteId &&
                            (
                                link.source.proposalId in scope.proposalIds ||
                                    facts[scope.noteId]?.agendas.orEmpty().any {
                                        it.agendaId in scope.agendaIds && link.source.proposalId in it.proposalIds
                                    }
                                )
                    } && group.predecessors.any { scope ->
                        scope.noteId == link.target.noteId &&
                            (
                                link.target.proposalId in scope.proposalIds ||
                                    facts[scope.noteId]?.agendas.orEmpty().any {
                                        it.agendaId in scope.agendaIds && link.target.proposalId in it.proposalIds
                                    }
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
                fun valid(ref: NoteDeletionReconnectionResult.Reference) = alive[ref.noteId]?.heads.orEmpty().any {
                    it.key.proposalId == ref.proposalId && it.closeReason != ProposalCloseReason.RETRACTED
                }
                fun links(items: List<NoteDeletionReconnectionResult.Link>) = items.filter {
                    it.source.noteId !in renewedMeetings && valid(it.source) && valid(it.target)
                }.map {
                    ProjectMeetingLinks.MeetingLink(
                        it.kind,
                        it.reason,
                        it.evidenceSequences,
                        endpoint(it.source),
                        endpoint(it.target),
                    )
                }
                val agendaSources = group.successors.filterNot { it.noteId in renewedAgendas }.flatMap { scope ->
                    scope.agendaIds.map { ProjectMeetingLinks.AgendaEnd(scope.noteId, it) }
                }.toSet()
                val agendaTargets = group.predecessors.flatMap { scope ->
                    scope.agendaIds.map { ProjectMeetingLinks.AgendaEnd(scope.noteId, it) }
                }.toSet()
                addedMeetings += links(answer.meetingLinks)
                addedConflicts += links(answer.conflicts)
                addedAgendas += answer.agendaLinks.filter { link ->
                    link.source.noteId !in renewedAgendas &&
                        alive[link.source.noteId]?.agendas.orEmpty().any { it.id == link.source.agendaId } &&
                        (
                            alive[link.target.noteId]?.agendas.orEmpty().any { it.id == link.target.agendaId } ||
                                (
                                    singleAgendaPredecessor && link.target.noteId !in alive &&
                                        link.target.agendaId in outsideAgendas[link.target.noteId].orEmpty()
                                    )
                            )
                }.map {
                    ProjectMeetingLinks.AgendaLink(
                        ProjectMeetingLinks.AgendaEnd(it.source.noteId, it.source.agendaId),
                        ProjectMeetingLinks.AgendaEnd(it.target.noteId, it.target.agendaId),
                    )
                }
                current = current.copy(
                    meetingLinks = current.meetingLinks.filterNot(::scoped),
                    conflicts = current.conflicts.filterNot(::scoped),
                    agendaLinks = current.agendaLinks.filterNot {
                        it.source in agendaSources && it.target in agendaTargets
                    },
                )
            }
            current = current.copy(
                meetingLinks = (current.meetingLinks + addedMeetings).distinct(),
                conflicts = (current.conflicts + addedConflicts).distinct(),
                agendaLinks = (current.agendaLinks + addedAgendas).distinct(),
            )
        }
        return current.copy(
            meetingLinks = current.meetingLinks.filter {
                it.source.noteId in visible &&
                    (it.target.noteId == null || it.target.noteId in visible)
            },
            conflicts = current.conflicts.filter {
                it.source.noteId in visible &&
                    (it.target.noteId == null || it.target.noteId in visible)
            },
            // 단일 previous는 창 밖 수락 끝점도 다중성 계산에만 씁니다. 입력에는 창 안 끝점만 반환합니다.
            agendaLinks = current.agendaLinks.groupBy { it.source }.values
                .filter { !singleAgendaPredecessor || it.map { link -> link.target }.distinct().size == 1 }
                .flatten().filter { it.source.noteId in visible && it.target.noteId in visible },
        )
    }
}
