package com.heymoa.workspace.infra

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/**
 * 초대 메일 발송 상한 (APP-776). 초대 하나가 메일 한 통이라 **초대 생성 수가 곧 발송 수**다.
 *
 * 두 기준으로 센다. 워크스페이스별로는 세지 않는다 — 워크스페이스는 누구나 만들 수 있고 만든 사람이
 * ADMIN 이라, 새로 만들면 우회된다.
 */
@ConfigurationProperties(prefix = "invitation.rate-limit")
data class InvitationRateLimitProperties(
    /** 한 사람이 [window] 안에 만들 수 있는 초대 수. */
    val perInviter: Int = 30,
    /** 한 주소가 [window] 안에 받을 수 있는 초대 수. 모든 워크스페이스·초대자를 합산한다. */
    val perInvitee: Int = 3,
    val window: Duration = Duration.ofDays(1),
)
