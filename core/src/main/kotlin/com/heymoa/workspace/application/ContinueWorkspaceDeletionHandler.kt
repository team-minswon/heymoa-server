package com.heymoa.workspace.application

import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.shared.application.AgentChatPurgePort
import com.heymoa.shared.domain.AiDeletionOutboxEvent
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Duration

/**
 * 삭제 중인 워크스페이스를 한 걸음 지운다(PRO-69, APP-1380). `WORKSPACE_DELETED` 아웃박스 행 하나가 한 걸음이다.
 *
 * - 노트가 남았으면 하나를 **새 트랜잭션**에서 지우고(노트 삭제와 같은 프로젝트 → 노트 잠금, 같은 아웃박스) 다음 걸음 행을 쓴다
 * - 없으면 새 트랜잭션에서 워크스페이스 → 프로젝트를 잠그고, 그사이 생긴 노트가 없으면 채팅을 대화를 지우는 하나의 길
 *   ([AgentChatPurgePort], `CHAT_DELETED` 포함)로 지운 뒤 나머지를 지우며 ai 에 프로젝트마다 `PROJECT_DELETED` 를 같은 트랜잭션에
 *   남긴다. 노트가 생겼으면 다음 걸음으로 넘긴다
 *
 * 걸음이 실패하면 아웃박스가 그 행을 재시도하고(지표 `outbox.failed.rows`), 프로세스가 죽어도 행이 남아 남은 것부터 잇는다. 같은
 * 워크스페이스에 걸음이 둘 겹쳐도(재개 스케줄러) 노트 삭제는 멱등이고 마지막 트랜잭션은 워크스페이스 락으로 한 번만 지운다.
 */
@Component
class ContinueWorkspaceDeletionHandler(
    private val notes: WorkspaceNoteDeletionPort,
    private val store: WorkspaceDeletionStorePort,
    private val chats: AgentChatPurgePort,
    private val workspaces: WorkspaceRepository,
    private val outbox: OutboxEventRepository,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    private val newTransaction = TransactionTemplate(transactionManager).apply {
        propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
    }

    /** 아웃박스 발행 트랜잭션 안에서 부른다. 다음 걸음 행은 그 트랜잭션에 써서 이 행의 발행 표시와 함께 커밋된다. */
    fun step(workspaceId: String, requestedBy: String) {
        val noteId = notes.nextNoteId(workspaceId)
        val done = if (noteId != null) {
            newTransaction.executeWithoutResult { notes.delete(noteId, requestedBy) }
            false
        } else {
            newTransaction.execute { finish(workspaceId) } == true
        }
        if (!done) outbox.save(WorkspaceDeletionHandler.step(workspaceId, requestedBy, clock.instant()))
    }

    private fun finish(workspaceId: String): Boolean {
        val workspace = workspaces.findByIdForUpdate(workspaceId) ?: return true
        if (!workspace.isDeleting) {
            log.warn("워크스페이스 삭제 건너뜀: workspaceId={}, reason=not_deleting", workspaceId)
            return true
        }
        val projectIds = store.lockProjectIds(workspaceId)
        if (store.hasNotes(workspaceId)) return false
        val chatCount = chats.deleteAllInWorkspace(workspaceId)
        store.purge(workspaceId)
        val now = clock.instant()
        projectIds.forEach { projectId ->
            outbox.save(
                OutboxEvent.of(
                    eventType = AiDeletionOutboxEvent.PROJECT_DELETED.name,
                    aggregateId = projectId,
                    payload = mapOf("projectId" to projectId, "deletedAt" to now.toString()),
                    now = now,
                ),
            )
        }
        log.info(
            "워크스페이스 삭제 완료: workspaceId={}, projectCount={}, chatCount={}, elapsedMs={}",
            workspaceId,
            projectIds.size,
            chatCount,
            workspace.deletingSince?.let { Duration.between(it, now).toMillis() },
        )
        return true
    }
}
