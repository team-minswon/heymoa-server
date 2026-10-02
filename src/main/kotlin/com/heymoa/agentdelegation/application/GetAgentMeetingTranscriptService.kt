package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.dto.AgentTranscriptLine
import com.heymoa.agentdelegation.application.dto.AgentTranscriptPage
import com.heymoa.diarization.application.DiarizationViewHandler
import com.heymoa.note.application.NoteParticipantHandler
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.project.application.ProjectRepository
import com.heymoa.transcription.application.TranscriptQueryDao
import com.heymoa.transcription.application.dto.NoteTranscript
import com.heymoa.transcription.application.dto.TranscriptSegmentProjection
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 외부 에이전트가 읽는 회의 하나의 확정 전사. 저장되는 발화는 모두 확정본이라(잠정 발화는 이벤트로만 흐른다) 거를 것이
 * 없고, 진행 중인 회의는 그 시점까지 저장된 발화만 나온다.
 *
 * 회의는 **위임한 워크스페이스 안**이어야 한다. 노트 접근 확인(`NoteAccessHandler`)은 멤버인지만 보므로 여기서 묶는다 —
 * 밖이면 없는 회의와 같은 예외다(`ResolveAgentScreenService` 와 같은 판정).
 */
@Service
class GetAgentMeetingTranscriptService(
    private val access: WorkspaceAccessHandler,
    private val projects: ProjectRepository,
    private val notes: NoteRepository,
    private val transcripts: TranscriptQueryDao,
    private val participants: NoteParticipantHandler,
    private val diarization: DiarizationViewHandler,
) {
    @Transactional(readOnly = true)
    operator fun invoke(
        userId: String,
        workspaceId: String,
        meetingId: String,
        afterStartedAtMs: Long?,
        afterSequence: Long?,
    ): AgentTranscriptPage {
        access.requireMember(workspaceId, userId)
        val note = notes.findById(meetingId) ?: throw NoteNotFoundException()
        projects.findByIdAndWorkspaceId(note.projectId, workspaceId) ?: throw NoteNotFoundException()

        // 커서가 없으면 처음부터다. 회의 축은 0 부터라 (-1, -1) 뒤는 전부다
        val page = transcripts.findAfter(meetingId, afterStartedAtMs ?: -1, afterSequence ?: -1, PAGE_SIZE + 1L)
        val names = participants.resolve(meetingId).associate { it.participantId to it.name }
        val view = diarization.of(meetingId)
        val labels = if (view.status == NoteTranscript.Diarization.Status.MAPPED) {
            view.speakers.associate { it.label to it.assignedParticipantId }
        } else {
            null
        }
        val lines = page.take(PAGE_SIZE).map {
            AgentTranscriptLine(it.segmentId, it.startedAtMs, it.sequence, speakerOf(it, labels, names), it.text)
        }
        return AgentTranscriptPage(meetingId, note.title, note.meetingStatus, lines, page.size > PAGE_SIZE)
    }

    companion object {
        /** 한 쪽의 발화 수. 운영에서 25,000 토큰 아래인지 실측해 고친다(spec 「열린 질문」). */
        const val PAGE_SIZE = 300

        /**
         * 화면과 같은 화자 규칙(web `speaker-identity` · 회의록 복사). 발화에 직접 붙인 참석자가 먼저고, 없으면 라벨에 붙인
         * 참석자, 그것도 없으면 「화자 A」다. **화자 분리 전([labels] 가 `null`)에는 라벨을 내보내지 않는다** — 아직 아무도
         * 아닌 이름이라, 회의록 복사처럼 빼는 편이 사실에 가깝다.
         *
         * 이름을 못 찾는 참석자(그사이 빠진 참석 기록)는 라벨로 물러난다.
         */
        fun speakerOf(
            segment: TranscriptSegmentProjection,
            labels: Map<String, String?>?,
            names: Map<String, String>,
        ): String? {
            segment.assignedParticipantId?.let { id -> names[id]?.let { return it } }
            val label = segment.speakerLabel ?: return null
            if (labels == null) return null
            return labels[label]?.let { names[it] } ?: "화자 $label"
        }
    }
}
