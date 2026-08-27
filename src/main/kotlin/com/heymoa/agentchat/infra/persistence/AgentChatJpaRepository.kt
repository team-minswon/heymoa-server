package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.domain.AgentChat
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.Instant

interface AgentChatJpaRepository : JpaRepository<AgentChat, String> {
    fun findByIdAndUserId(id: String, userId: String): AgentChat?

    /**
     * `last_seq` 를 [size] 만큼 민다. **조건부가 아니라 상대 증가다** — 로드 후 더하면 동시
     * 발급에서 두 스레드가 같은 천장을 읽어 번호가 겹친다.
     *
     * `updated_at` 을 같이 미는 것이 의도다. 블록을 뗄 때가 곧 그 대화에 활동이 있을 때라,
     * 목록 정렬이 참이 되는 자리가 여기 하나이고 쿼리가 안 늘어난다.
     */
    @Modifying(clearAutomatically = true)
    @Query("update AgentChat c set c.lastSeq = c.lastSeq + :size, c.updatedAt = :now where c.id = :id")
    fun allocateSeqBlock(id: String, size: Long, now: Instant): Int

    /**
     * ★ **정렬이 참이 되는 자리다.** 목록이 `updated_at` 역순인데 메시지도 턴도 다른 표라,
     * 대화 행 자체를 건드리는 것이 없으면 정렬이 조용히 **생성 역순**이 되고 「옛 대화에 이어
     * 쓰면 위로 올라온다」가 **화면상 멀쩡한 채로** 거짓이 된다.
     *
     * ⚠️ **번호 블록을 떼는 UPDATE 로는 부족하다.** 블록이 1,000이라 **첫 턴에서 뗀 블록을
     * 그 뒤 턴들이 재사용**하고, 그동안 `allocateSeqBlock` 이 아예 안 돈다 — 대화 A 를 쓰고
     * B 를 쓰고 다시 A 에 질문하면 A 가 B 아래에 남는다. **턴 시작마다** 민다.
     *
     * ★ **`clearAutomatically` 를 안 켠다.** 이 UPDATE 는 턴 생성 트랜잭션 안에서 도는데,
     * 그때 아직 안 나간 **질문 행 insert 와 제목 변경**이 컨텍스트에 있다. 비우면 그것들이
     * 통째로 사라진다 — **오류 없이 질문이 없어진다.** 대신 `flushAutomatically` 로 그것들을
     * 먼저 내보내고, 그 뒤에 이 UPDATE 가 시각을 덮는다.
     */
    @Modifying(flushAutomatically = true)
    @Query("update AgentChat c set c.updatedAt = :now where c.id = :id")
    fun touch(id: String, now: Instant): Int
}
