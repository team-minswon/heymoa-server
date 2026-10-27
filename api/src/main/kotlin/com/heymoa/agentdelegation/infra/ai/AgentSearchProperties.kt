package com.heymoa.agentdelegation.infra.ai

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/**
 * MCP `search` 가 ai 대상 검색 하나를 기다리는 시간(APP-1463). 대상들은 병렬이라 도구 응답이 늦어지는 한도는 [readTimeout] 하나다 —
 * 따로 합류 한도를 두면 두 값이 어긋날 자리만 생긴다. 기본값은 잰 값이 아니다. ai 검색은 임베딩 한 번과 DB 조회라 몇 초 안에
 * 끝난다고 보고, 외부 호출 경계 로그의 `elapsedMs` 로 본다.
 */
@ConfigurationProperties("agent-search")
data class AgentSearchProperties(
    val connectTimeout: Duration = Duration.ofSeconds(2),
    val readTimeout: Duration = Duration.ofSeconds(10),
)
