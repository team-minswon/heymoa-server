package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentChat
import java.time.Instant

interface AgentChatRepository {
    fun save(chat: AgentChat): AgentChat

    fun findById(id: String): AgentChat?

    fun findByIdAndUserId(id: String, userId: String): AgentChat?

    /**
     * 마지막 활동 시각을 민다. **목록 정렬이 참이 되는 자리다** — 블록을 떼는 UPDATE 만으로는
     * 부족하다(블록이 1,000이라 그 뒤 턴들은 재사용하고 그동안 아예 안 돈다).
     */
    fun touch(chatId: String, now: Instant)

    /**
     * `last_seq` 를 [size] 만큼 밀고 **새 천장**을 돌려준다.
     *
     * 조건부 UPDATE 하나로 미는 이유: 로드 → 더하기 → 저장은 동시 발급에서 안 통한다. 같은
     * 대화에 두 스레드가 붙으면 둘 다 같은 천장을 읽고 **번호가 겹친다** — 겹치면 로그가 같은
     * 자리를 두 번 가리키고 재생이 그 위에 선다.
     *
     * 이 UPDATE 가 `updated_at` 도 같이 민다. **블록을 뗄 때가 곧 그 대화에 활동이 있을 때**라
     * 목록 정렬이 참이 되는 자리가 여기 하나이고 쿼리가 안 늘어난다.
     */
    fun allocateSeqBlock(chatId: String, size: Long): Long
}
