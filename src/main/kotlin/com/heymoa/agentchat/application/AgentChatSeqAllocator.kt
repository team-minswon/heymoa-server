package com.heymoa.agentchat.application

import org.springframework.stereotype.Component
import java.util.concurrent.ConcurrentHashMap

/**
 * 대화 스코프 번호를 발급한다. **DB 에서 블록을 떼어 그 안은 메모리로 준다.**
 *
 * 이벤트마다 UPDATE 하면 답 한 번에 수백 UPDATE 가 난다. 그렇다고 순수 메모리로 두면
 * **재시작할 때 커서가 뒤로 가서 남은 이벤트를 조용히 전부 버린다** — 오류가 안 나는 종류다.
 * 그래서 정본은 DB 이고 빠른 길만 메모리다.
 *
 * **번호가 촘촘하지 않다.** 재시작하면 블록의 잔여분이 버려져 구멍이 난다. 커서가
 * 「이보다 큰 것만」이라 무해하고, 로그가 요구하는 것도 촘촘함이 아니라 **순서**뿐이다.
 *
 * 번호는 **대화 스코프**다. 턴으로 자르면 승인이 한 턴을 두 스트림으로 나눌 때 그 이음매에
 * 구멍이 나고, 전역으로 두면 관계없는 대화의 변화가 커서를 밀어 대화 하나가 늘 뒤처져 보인다.
 */
@Component
class AgentChatSeqAllocator(private val agentChatRepository: AgentChatRepository) {
    private val blocks = ConcurrentHashMap<String, Block>()

    /**
     * 다음 번호. 같은 대화 안에서 단조 증가한다.
     *
     * `compute` 안에서만 상태를 만진다 — **키 단위 직렬화를 맵에서 이미 사 온다.** 락을 따로
     * 만들면 같은 것을 두 벌 갖게 된다.
     *
     * ★ **발급값을 람다 안에서 잡는다.** `compute` 가 돌려준 블록에서 밖에서 읽으면 그 사이
     * 다른 스레드가 같은 블록에 발급해 **번호가 겹친다** — 직렬화된 것은 블록 접근이지 그
     * 뒤의 읽기가 아니다. 겹치면 로그가 같은 자리를 두 번 가리키고 재생이 그 위에 선다.
     */
    fun next(chatId: String): Long {
        var issued = 0L
        blocks.compute(chatId) { _, existing ->
            val block = existing?.takeIf { it.hasRoom() } ?: allocate(chatId)
            issued = block.issue()
            block
        }
        return issued
    }

    /**
     * 새 블록을 떼고 그 천장을 읽는다.
     *
     * 이 UPDATE 가 `updated_at` 도 같이 민다 — **블록을 뗄 때가 곧 그 대화에 활동이 있을 때**라
     * 목록 정렬이 참이 되는 자리가 여기 하나이고 쿼리가 안 늘어난다.
     */
    private fun allocate(chatId: String): Block {
        val ceiling = agentChatRepository.allocateSeqBlock(chatId, SEQ_BLOCK_SIZE)
        return Block(nextSeq = ceiling - SEQ_BLOCK_SIZE + 1, ceiling = ceiling)
    }

    private class Block(private var nextSeq: Long, private val ceiling: Long) {
        fun hasRoom(): Boolean = nextSeq <= ceiling

        /** 발급값을 **돌려준다.** 블록에 남겨 두면 호출부가 임계 구역 밖에서 읽게 된다. */
        fun issue(): Long = nextSeq++
    }

    companion object {
        /**
         * 한 번에 떼는 번호 개수.
         *
         * **안 잰 값이다.** 「답 하나가 프레임을 몇 개 내는가」를 재면 블록 하나가 답 몇 개를
         * 덮는지 나오는데, 그것을 아직 안 쟀다 — 릴레이가 턴마다 찍는 `eventCount` 가 그 값이다.
         *
         * 크게 잡을수록 UPDATE 는 줄고 재시작 때 버려지는 구멍이 커진다. 구멍은 무해하므로
         * 이 축의 위험은 한쪽뿐이다.
         */
        const val SEQ_BLOCK_SIZE = 1000L
    }
}
