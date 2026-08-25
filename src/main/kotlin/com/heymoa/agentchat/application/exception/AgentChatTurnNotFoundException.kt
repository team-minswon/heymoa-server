package com.heymoa.agentchat.application.exception

import com.heymoa.common.domain.BaseException

/**
 * 그 대화에 그 턴이 없다.
 *
 * **대화 없음으로 접지 않는다.** 접으면 화면이 「대화가 사라졌다」로 읽고 통째로 다시 연다 —
 * 실제로는 대화는 멀쩡하고 턴 id 만 낡은 것이다. 소유권 판정(남의 대화 → 404)이 이보다
 * **먼저** 지나므로, 이 예외가 남의 대화의 턴 존재를 흘리지 않는다.
 */
class AgentChatTurnNotFoundException : BaseException("요청한 턴을 찾을 수 없습니다.")
