package com.heymoa.agentchat.application.exception

/** AI SSE 스트림이 비정상 종료(upstream 오류·종료 이벤트 없이 끊김)됐을 때. 컨트롤러가 emitter를 오류 종료시킨다. */
class AgentChatStreamException(message: String? = null, cause: Throwable? = null) : RuntimeException(message, cause)
