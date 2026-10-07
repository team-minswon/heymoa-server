package com.heymoa.agentchat.infra

import org.springframework.boot.context.properties.ConfigurationProperties

/** 에이전트 일괄 쓰기 한 번(승인 카드 한 장)에 실을 수 있는 항목 수. 넘으면 요청 검증이 400 으로 거절한다. */
@ConfigurationProperties("agent-chat.batch-write")
data class AgentBatchWriteProperties(val maxItems: Int = 50)
