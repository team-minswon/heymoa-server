package com.heymoa.shared.infra

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/**
 * 신규 워크스페이스 회의 시작 알림(운영자가 최근 가입자의 실사용을 보는 용도). 알림 자체는 Grafana 가 로그 한 줄을 읽어 보낸다.
 *
 * @property window 워크스페이스를 만든 지 이 기간이 안 지났으면 신규로 본다.
 * @property excludeUserIds 팀·시험 계정의 TSID. 이 사용자가 시작한 회의는 남기지 않는다.
 */
@ConfigurationProperties("alerts.new-workspace")
data class NewWorkspaceAlertProperties(
    val enabled: Boolean = true,
    val window: Duration = Duration.ofDays(7),
    val excludeUserIds: List<String> = emptyList(),
)
