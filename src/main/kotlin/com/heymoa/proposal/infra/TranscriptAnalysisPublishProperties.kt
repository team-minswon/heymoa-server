package com.heymoa.proposal.infra

import org.springframework.boot.context.properties.ConfigurationProperties

/**
 * [kick] 은 운영 노브가 아니라 **검사 이음매**다. 스위퍼를 직접 불러 결과를 보는 검사는 apply
 * 커밋 직후의 kick 이 먼저 발행해 버리면 되돌리고 시작해야 하는데, 그 되돌리기가 kick 을
 * 기다리는 일이라 붐비는 러너에서 깨졌다. 빈을 통째로 없애는 조건 대신 이 분기를 둔다 —
 * 조건이면 tick 과 kick 이 같이 사라져 tick 만 끄는 선택지가 없어진다.
 */
@ConfigurationProperties(prefix = "transcript-analysis.publish")
data class TranscriptAnalysisPublishProperties(val batchSize: Int, val kick: Boolean = true)
