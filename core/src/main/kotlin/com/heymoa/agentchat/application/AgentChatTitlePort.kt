package com.heymoa.agentchat.application

interface AgentChatTitlePort {
    /** ai 가 짓지 못했다고 거절하면(422) null 입니다. 닿지 않거나 5xx 면 던집니다(큐가 재배달합니다). */
    fun generate(question: String, answer: String): String?
}
