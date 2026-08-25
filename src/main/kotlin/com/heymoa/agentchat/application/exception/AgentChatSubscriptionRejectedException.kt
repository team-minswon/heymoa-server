package com.heymoa.agentchat.application.exception

import com.heymoa.common.domain.BaseException

/**
 * 동시 구독 상한을 넘겼다.
 *
 * **턴은 계속 돈다.** 여기서 거부되는 것은 「이 연결을 못 받는다」이지 「답을 못 만든다」가
 * 아니다 — 브라우저가 잠시 뒤 다시 붙으면 버퍼에 쌓인 것부터 이어받는다. 그래서 화면이
 * 이것을 **재시도 가능한 연결 실패**로 그려야 하고, 턴을 실패로 그리면 안 된다.
 */
class AgentChatSubscriptionRejectedException : BaseException("지금은 연결이 많아 스트림을 열 수 없습니다.")
