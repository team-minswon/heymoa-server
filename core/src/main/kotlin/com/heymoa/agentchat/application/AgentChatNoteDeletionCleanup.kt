package com.heymoa.agentchat.application

import com.heymoa.note.application.NoteDeletionCleanup
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

/**
 * 노트를 지우면 그 노트에 딸린 대화도 지운다(APP-1409, 처리방침 「노트를 삭제하면 함께 삭제」).
 *
 * **딸린 대화 = 질문이 하나 이상 있고, 모든 질문의 범위가 정확히 이 노트 하나인 대화.** 대화는 노트를 소유자로 갖지 않고(V33) 범위는
 * 질문마다 붙는다. 대화 패널은 화면을 옮겨도 이어지므로, 이 노트에서 시작했어도 다른 노트·프로젝트·범위 없음으로 이어 물은 대화는
 * 다른 자료에 대한 대화이기도 하다 — 그것을 지우면 남은 노트의 대화까지 사라지므로 남긴다. 남는 대화의 이 노트 참조는 읽을 때
 * [ScopeRefResolver] 가 제목을 비워 끊는다(행의 id 는 개인정보가 아니라 고쳐 쓰지 않는다).
 *
 * 노트 삭제 트랜잭션(프로젝트 → 노트 잠금) 안에서 대화 행을 `FOR UPDATE` 로 잠근다. 턴 생성은 범위 노트를 `FOR SHARE` 로 먼저
 * 잡으므로, 삭제 직전에 들어온 이 노트 범위의 첫 질문도 커밋된 뒤에 이 조회가 본다.
 */
@Component
class AgentChatNoteDeletionCleanup(
    private val agentChatRepository: AgentChatRepository,
    private val deletion: AgentChatDeletionHandler,
) : NoteDeletionCleanup {
    private val log = LoggerFactory.getLogger(javaClass)

    override fun deleteReferences(noteId: String, projectId: String, requestedBy: String) {
        val chats = agentChatRepository.findAllOnlyAboutNoteForUpdate(noteId, projectId)
        if (chats.isEmpty()) return
        deletion.delete(chats)
        log.info("노트 삭제로 에이전트 챗 삭제: userId={}, noteId={}, chatCount={}", requestedBy, noteId, chats.size)
    }
}
