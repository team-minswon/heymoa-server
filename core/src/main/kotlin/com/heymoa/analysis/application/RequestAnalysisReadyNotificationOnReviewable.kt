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

/**
 * 분석 흐름이 검토 가능이 되면 분석 요청자에게 「검토할 결과가 준비되었습니다」 웹 알림을 요청한다(PRO-67 I22).
 *
 * **커밋 뒤 + 새 트랜잭션**이다. 이 이벤트는 분석 콜백을 저장하는 트랜잭션 안에서 나오므로 같은 트랜잭션에서 알림을 만들다 실패하면
 * 콜백 저장이 롤백된다. 알림은 분석 결과보다 덜 중요하다. 실패는 버린다 — 재시도·소급 스위퍼가 없어 그 알림은 영영 사라지므로
 * ERROR 로 남겨 `heymoa error logs` 경보에 걸리게 한다. 커밋 직후 죽으면 알림 하나를 잃는다.
 *
 * - 생산은 DB 운영 플래그 `analysis_ready_produce` 가 켜졌을 때만 한다(기본 꺼짐). 호환 reader 가 모든 인스턴스에 나가고 새 종류를
 *   그리는 web 이 배포된 뒤에 켠다.
 * - 수신자는 흐름을 정하는 요청(요청 A)의 요청자이고 지금 그 워크스페이스 멤버일 때만 보낸다(떠난 사람에게 제목을 보내지 않는다).
 * - 노트당 한 번이다(`ANALYSIS_READY:<noteId>`). 그 밖에 **이 사건이 요청 A 자신의 변화로 생겼을 때만** 보낸다 — 이미 검토 가능한
 *   옛 노트에서 관계만 다시 요청해도 같은 이벤트가 나오는데, 그때 만들면 꺼져 있던 동안·플래그를 켜기 전의 분석을 소급해 알린다.
 * - 표시용 값(제목·워크스페이스 이름·자동 종료 여부)은 여기서 채운다. 알림 도메인은 노트·분석보다 아래 층이라 읽지 못한다.
 */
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
        // 꺼져 있으면(기본) 새 트랜잭션·연결을 열지 않는다. 플래그는 실행 직전에 읽는다
        runCatching { if (flags.read().analysisReadyProduce) newTransaction.executeWithoutResult { request(event) } }
            .onFailure {
                // 예외 객체는 넘기지 않는다 — SQL 예외가 알림 payload(회의 제목)를 메시지에 안고 올 수 있다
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
        /** 알림 정책 표의 종류 이름. 분석은 알림보다 위 층이지만 이벤트는 `shared` 라 이름으로 싣는다. */
        private const val NOTIFICATION_KIND = "ANALYSIS_READY"

        /**
         * 요청 A 가 이만큼 안에 바뀌었으면 이 사건의 원인으로 본다. 저장과 발행은 같은 트랜잭션의 몇 ms 사이다.
         * ponytail: 시각 창으로 원인을 추정한다. 이벤트가 원인 요청 id 를 싣게 되면 그것으로 바꾼다.
         */
        private val OWN_CHANGE_WINDOW: Duration = Duration.ofMinutes(1)
    }
}
