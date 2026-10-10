package com.heymoa.agentchat.domain

/** 사람이 승인 카드에 고른 답입니다. claim 때 승인 행에 같이 쓰고, ai 재개 요청에는 이름 그대로 실립니다. */
enum class ToolApprovalDecision { APPROVED, REJECTED }
