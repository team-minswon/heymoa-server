package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.dto.AgentLinkEvidence
import com.heymoa.agentdelegation.application.dto.AgentMeetingLink
import com.heymoa.agentdelegation.application.dto.AgentProjectMeetingLinks
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.project.application.ProjectMeetingLinksHandler
import com.heymoa.project.application.dto.ProjectMeetingLinks
import com.heymoa.shared.infra.AnalysisProperties
import com.heymoa.transcription.application.TranscriptSegmentRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 외부 에이전트가 읽는 프로젝트의 회의 간 연결(APP-1460) — 「지난 회의의 무엇을 이 회의가 이었나·뒤집었나」. 화면 회의 간
 * 연결과 같은 조립이고, 같은 범위(최근 끝난 회의 [AnalysisProperties.meetingLinkNotes] 개)를 쪽 나눔 없이 낸다. AI 가 후보 →
 * 검증으로만 정하고 사람이 확정하는 단계가 없어 도구가 `AI_PROPOSAL` 로 낸다. 판정을 따져 볼 수 있게 근거 발화를 같이 준다.
 *
 * 이름이 `GetAgentMeetingLinksService` 가 아닌 것은 같은 단순 이름의 인앱 챗봇 서비스(`agentcontext`)가 있어 빈 이름이 겹치기
 * 때문이다.
 */
@Service
class GetAgentProjectMeetingLinksService(
    private val scope: AgentMeetingScopeHandler,
    private val notes: NoteRepository,
    private val links: ProjectMeetingLinksHandler,
    private val segments: TranscriptSegmentRepository,
    private val properties: AnalysisProperties,
) {
    @Transactional(readOnly = true)
    operator fun invoke(
        userId: String,
        workspaceId: String,
        projectId: String,
        meetingId: String?,
    ): AgentProjectMeetingLinks {
        scope.requireProject(userId, workspaceId, projectId)
        // 다른 프로젝트의 회의로 좁히면 빈 결과가 성공으로 나가 「연결 없음」으로 읽힌다 — 없는 회의와 같게 거절한다
        if (meetingId != null && notes.findById(meetingId)?.projectId != projectId) throw NoteNotFoundException()
        val found = links.read(projectId, meetingId)

        // 근거 순번은 연결을 만든 회의(출발 쪽)의 것이다. 출발 회의마다 한 번 읽는다
        val all = found.meetingLinks + found.conflicts
        val segmentsBySource = all.mapNotNull { link -> link.source.noteId?.let { it to link.evidenceSequences } }
            .groupBy({ it.first }, { it.second })
            .mapValues { (noteId, sequences) ->
                segments.findAllByNoteIdAndSequenceIn(noteId, sequences.flatten().toSet()).associateBy { it.sequence }
            }
        fun withEvidence(link: ProjectMeetingLinks.MeetingLink): AgentMeetingLink {
            val source = link.source.noteId
            val bySequence = source?.let { segmentsBySource[it] }.orEmpty()
            // 찾지 못한 순번(지워진 발화)은 뺀다 — 따라갈 수 없는 근거를 건네지 않는다
            val evidence = link.evidenceSequences.mapNotNull { sequence ->
                bySequence[sequence]?.let {
                    AgentLinkEvidence(checkNotNull(source), checkNotNull(it.id), it.startedAtMs)
                }
            }
            return AgentMeetingLink(link, evidence)
        }
        return AgentProjectMeetingLinks(
            projectId = projectId,
            recentEndedMeetings = properties.meetingLinkNotes,
            meetings = found.notes,
            links = found.meetingLinks.map(::withEvidence),
            conflicts = found.conflicts.map(::withEvidence),
            agendaLinks = found.agendaLinks,
        )
    }
}
