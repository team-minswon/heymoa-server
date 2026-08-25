package com.heymoa.agentchat.application.dto

/**
 * 릴레이가 만들어 버퍼로 흘려보내는 프레임 하나.
 *
 * **`data`에 봉투를 안 씌운다.** [data]는 선에 나가는 `data:` 줄 그 자체이고, 대화 id는
 * URL에 이미 있고 턴 id는 그것이 필요한 이벤트의 payload 안에 있다. [chatId]는 **버퍼가
 * 어느 대화 것인지 가르는 데만** 쓰이고 선에 안 나간다.
 *
 * 하트비트는 여기 안 들어온다. 연결당 사실이라 구독자가 0인 턴은 하나도 안 쏴야 한다.
 */
data class AgentChatEvent(val chatId: String, val name: String, val data: String)

/**
 * **스트림을 닫는** 프레임. 이것을 받으면 구독이 끝난다.
 *
 * 표현 계층이 아니라 여기 있는 이유: 버퍼도 이 집합을 안다. 끝난 턴의 종료 프레임을 다음 턴의
 * 구독에 물려주면 **그 스트림이 앞 답을 재생하고 곧바로 닫힌다.**
 *
 * `tool_approval_request`는 아직 없다 — 승인이 턴을 세우고 재개가 새 스트림을 여는 것은
 * APP-487이고, 지금은 승인 프레임도 같은 스트림 안에서 흘러간다.
 */
val STREAM_CLOSING_EVENTS = setOf("message_end", "turn_failed", "turn_cancelled")
