package com.heymoa.project.domain

/** 할 일 이력 한 판을 만든 변경 경로입니다. 판 이력 응답과 MCP `source.revisionBy` 로 나갑니다. */
enum class ProjectTaskChangeSource { MEMBER, AGENT_CHAT, EXTERNAL_AGENT }
