package com.heymoa.analysis.application

import com.heymoa.note.application.FollowupFlagsHandler
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.PausedMeetingFollowupHandler
import com.heymoa.note.domain.MeetingEndedBy
import com.heymoa.shared.application.ProjectReader
import com.heymoa.shared.application.event.MeetingAnalysisChangedEvent
import com.heymoa.shared.application.event.NotificationRequested
import com.heymoa.shared.domain.MeetingAnalysisFlowStatus
import com.heymoa.workspace.application.WorkspaceMemberRepository
import com.heymoa.workspace.application.WorkspaceRepository
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.event.TransactionalEventListener
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration

@Component
class RequestAnalysisReadyNotificationOnReviewable(
    private val requests: MeetingAnalysisRequestRepository,
    private val notes: NoteRepository,
    private val projects: ProjectReader,
    private val workspaces: WorkspaceRepository,
    private val members: WorkspaceMemberRepository,
    private val flags: FollowupFlagsHandler,
    private val followups: PausedMeetingFollowupHandler,
    private val events: ApplicationEventPublisher,
    transactionManager: PlatformTransactionManager,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    private val newTransaction = TransactionTemplate(transactionManager).apply {
        propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
    }

    @TransactionalEventListener
    fun on(event: MeetingAnalysisChangedEvent) {
        if (event.flow.status != MeetingAnalysisFlowStatus.REVIEWABLE) return
        runCatching { if (flags.read().analysisReadyProduce) newTransaction.executeWithoutResult { request(event) } }
            .onFailure {
                // 예외 객체는 넘기지 않습니다. SQL 예외가 알림 payload(회의 제목)를 메시지에 안고 올 수 있습니다
                log.error(
                    "검토 결과 준비 알림 요청 실패: noteId={}, exception={}, causeException={}",
                    event.noteId,
                    it.javaClass.simpleName,
                    it.cause?.javaClass?.simpleName ?: "-",
                )
            }
    }

    private fun request(event: MeetingAnalysisChangedEvent) {
        val primary = requests.findLatestPrimaryByNoteId(event.noteId) ?: return
        val touchedAt = listOfNotNull(
            primary.updatedAt,
            primary.settledAt,
            primary.expiredAt,
            primary.lateCallbackAt,
        ).max()
        if (touchedAt < event.occurredAt.minus(OWN_CHANGE_WINDOW)) return
        val note = notes.findById(event.noteId) ?: return
        val workspaceId = projects.findById(note.projectId)?.workspaceId ?: return
        val recipientId = primary.requestedBy
        if (members.findByWorkspaceIdAndUserId(workspaceId, recipientId) == null) {
            log.info("검토 결과 준비 알림 건너뜀: noteId={}, userId={}, reason=not_member", event.noteId, recipientId)
            return
        }
        val autoEnd = followups.noteAutoEnd(note, workspaceId)?.takeIf { it.endedBy == MeetingEndedBy.SYSTEM }
        events.publishEvent(
            NotificationRequested(
                kind = NOTIFICATION_KIND,
                recipientUserId = recipientId,
                resourceId = event.noteId,
                payload = mapOf(
                    "workspaceId" to workspaceId,
                    "workspaceName" to workspaces.findById(workspaceId)?.name,
                    "noteId" to event.noteId,
                    "noteTitle" to note.title,
                    "autoEnded" to (autoEnd != null),
                    "pausedBusinessDays" to autoEnd?.pausedBusinessDays,
                ),
                workspaceId = workspaceId,
            ),
        )
    }

    companion object {
        private const val NOTIFICATION_KIND = "ANALYSIS_READY"

        private val OWN_CHANGE_WINDOW: Duration = Duration.ofMinutes(1)
    }
}
