package com.heymoa.agentchat.application.dto

/** role=TOOL 메시지의 구조화된 승인/도구 실행 기록. tool은 도메인이 보장하는 non-null. */
data class ToolEventResult(val tool: String, val decision: String?, val status: String?, val url: String?)
