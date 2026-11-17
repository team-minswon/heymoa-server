package com.heymoa.agentchat.application.exception

import com.heymoa.shared.domain.BaseException

class AgentChatSubscriptionRejectedException : BaseException("지금은 연결이 많아 스트림을 열 수 없습니다.")
