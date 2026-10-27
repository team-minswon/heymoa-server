package com.heymoa.project.domain

/**
 * 할 일 이력 한 판을 만든 변경 경로입니다. 판 이력 응답과 MCP `source.revisionBy` 로 나갑니다(APP-1461) — web 이 「에이전트가
 * 바꿈」을 보이고 되돌립니다. [EXTERNAL_AGENT] 판에는 바꾼 위임의 id 가 함께 남습니다.
 */
enum class ProjectTaskChangeSource { MEMBER, AGENT_CHAT, EXTERNAL_AGENT }
