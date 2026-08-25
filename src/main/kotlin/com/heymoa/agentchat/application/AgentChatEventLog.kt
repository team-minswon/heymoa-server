package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatEvent
import com.heymoa.agentchat.application.dto.AgentChatEventReplay
import java.time.Instant

/**
 * 나중에 붙은 쪽이 읽는 **과거**. 살아 있는 구독자에게 즉시 미는 팬아웃([AgentChatEventBuffer])과
 * 일부러 갈라 뒀다.
 *
 * **둘은 지우는 규칙이 달라서 못 합친다.** 링은 「못 따라가는 구독자 하나」 때문에 앞을 버리고
 * (그 구독자만 손해다), 로그는 「이 대화가 끝났고 조용하다」 때문에 버린다(모두가 손해다).
 * 한 자료구조에 두 규칙을 얹으면 늦게 읽는 탭 하나가 다른 탭의 재생을 지운다.
 *
 * **인터페이스가 넷인 것이 이음매다.** 지금 뒤에 서는 것은 프로세스 메모리
 * ([InMemoryAgentChatEventLog])라 인스턴스가 둘이 되면 재생이 반만 닿는다. 그때 Redis 로
 * 갈아타는 자리가 여기이고, 부르는 쪽은 한 줄도 안 바뀐다.
 *
 * **번호 순서로만 커밋된다.** 커밋 순서가 발급 순서와 갈리면 `readAfter` 가 「이보다 큰 것만」
 * 필터로 앞 번호를 조용히 건너뛴다. 지키는 방법은 대화당 플러시 직렬화 하나다.
 */
interface AgentChatEventLog {
    /**
     * 굳힌다. **한 대화의 것을 번호 순서로** 넘겨야 한다 — 이 계약을 부르는 쪽이 진다.
     *
     * 목록으로 받는 이유는 주기 플러시가 여러 프레임을 한 번에 넘기기 때문이고, 그것이 곧
     * 「이 묶음은 쪼개지지 않는다」는 뜻이다.
     */
    fun appendAll(events: List<AgentChatEvent>)

    /** [after]보다 **큰** 번호만. 목록과 바닥을 한 값으로 준다 — 이유는 [AgentChatEventReplay]에. */
    fun readAfter(chatId: String, after: Long): AgentChatEventReplay

    /**
     * 굳은 마지막 번호. 아무것도 안 굳었으면 `null`.
     *
     * ⚠️ **`agent_chats.last_seq` 를 이 자리에 쓰면 안 된다.** 그것은 블록 천장이라 지금 블록의
     * 남은 이벤트가 그 아래에 있고, 커서로 내려주면 브라우저가 **미래를 가리킨 채** 그것들을
     * 「이보다 큰 것만」 필터로 **에러 없이 전부 버린다.**
     */
    fun maxSeq(chatId: String): Long?

    /**
     * 조용하고 **도는 턴이 없는** 대화의 로그를 버린다. 버린 대화 수를 돌려준다.
     *
     * 도는 턴이 있으면 조용해도 안 버린다 — 승인 카드를 띄운 채 오래 나갔다 온 사람이 돌아와
     * 재개할 때 답의 앞부분을 잃는다.
     */
    fun deleteSettledBefore(threshold: Instant): Int
}
