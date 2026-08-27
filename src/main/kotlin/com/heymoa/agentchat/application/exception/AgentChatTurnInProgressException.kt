package com.heymoa.agentchat.application.exception

import com.heymoa.common.domain.BaseException

/**
 * 이 대화에 이미 도는 턴이 있다. `uq_agent_chat_turns_live`가 막는다.
 *
 * **실패가 아니라 재진입 신호다.** 여기 오는 것이 둘인데 — 앞 답이 끝나기 전에 던진 다음
 * 질문과, **응답을 못 받은 전송의 재시도** — 후자는 「이어받아라」는 뜻이다. 화면이 이것을
 * 오류 배너 + 「다시 보내기」로 그리면 눌러도 또 막혀 **무한 루프**가 된다.
 *
 * [activeTurnId]를 함께 싣는 이유: 없으면 409를 받은 화면이 곧바로 히스토리를 한 번 더 쳐서
 * 같은 것을 알아낸다. **경합에서 그 사이 턴이 끝났으면 `null`일 수 있고, 그것이 정상이다.**
 */
class AgentChatTurnInProgressException(val activeTurnId: String?) : BaseException("이미 답변을 만들고 있습니다.")
