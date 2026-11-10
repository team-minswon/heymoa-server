package com.heymoa.project.application

import com.heymoa.analysis.application.EndedMeetingQueryDao
import com.heymoa.analysis.application.MeetingAnalysisRequestRepository
import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.analysis.domain.MeetingAnalysisRequestKind
import com.heymoa.note.application.NoteDeletionReconnectionPort
import com.heymoa.note.application.NoteRepository
import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.shared.domain.MeetingAnalysisRegion
import io.hypersistence.tsid.TSID
import org.springframework.stereotype.Component
import java.time.Clock

@Component
class CaptureNoteDeletionReconnectionHandler(
    private val meetings: EndedMeetingQueryDao,
    private val links: ProjectMeetingLinksHandler,
    private val inputs: NoteDeletionReconnectionInputsHandler,
    private val codec: NoteDeletionReconnectionCodec,
    private val requests: MeetingAnalysisRequestRepository,
    private val outbox: OutboxEventRepository,
    private val clock: Clock,
    private val notes: NoteRepository,
) : NoteDeletionReconnectionPort {
    override fun capture(noteId: String, projectId: String, requestedBy: String) {
        var ended = meetings.findInProject(projectId, Int.MAX_VALUE)
        var deleted = ended.firstOrNull { it.noteId == noteId } ?: return
        var groups = NoteDeletionReconnectionGroups.collect(deleted, ended, links.readForDeletion(projectId, noteId))
        // 명제 쓰기와 같은 회의 잠금을 잡고 현재 판으로 범위를 다시 읽습니다.
        groups.flatMap { it.predecessors + it.successors }.map { it.noteId }.distinct().sorted().forEach {
            checkNotNull(notes.findByIdForUpdate(it))
        }
        if (groups.isNotEmpty()) {
            meetings.findReconnectionInputs(
                projectId,
                groups.flatMap { it.predecessors + it.successors }.map { it.noteId }.distinct(),
            )
            ended = meetings.findInProject(projectId, Int.MAX_VALUE)
            deleted = ended.first { it.noteId == noteId }
            groups = NoteDeletionReconnectionGroups.collect(deleted, ended, links.readForDeletion(projectId, noteId))
        }
        if (groups.isEmpty()) return
        val requestId = TSID.Factory.getTsid().toString()
        val input = checkNotNull(inputs.build(requestId, projectId, groups))
        val anchor = groups.flatMap { it.successors }.map { it.noteId }.min()
        requests.save(
            MeetingAnalysisRequest.create(
                requestId,
                anchor,
                requestedBy,
                codec.writeInput(input),
                listOf(MeetingAnalysisRegion.RELATIONS),
                MeetingAnalysisRequestKind.NOTE_DELETION_RECONNECTION,
            ),
        )
        outbox.save(
            OutboxEvent.of(
                eventType = ProjectOutboxQueueRoutes.NOTE_DELETION_RECONNECTION_REQUESTED,
                aggregateId = requestId,
                payload = mapOf(
                    "requestId" to requestId,
                    "projectId" to projectId,
                    "requestedAt" to clock.instant().toString(),
                ),
                now = clock.instant(),
            ),
        )
    }
}
