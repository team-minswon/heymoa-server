package com.heymoa.workspace.infra

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/**
 * 초대 메일 발송 상한 (APP-776). 초대를 만들면 메일이 한 통 나가므로 **만든 초대 수를 발송 시도 수로 보고** 센다.
 *
 * 주소 기준을 둘로 나눈다. 같은 사람이 같은 주소에 보내는 수([perInviterInvitee])는 좁게 잡아 취소 → 재초대 반복을
 * 막고, 주소 하나가 받는 전체 수([perInvitee])는 넉넉하게 잡는다. 전체 수만 좁게 두면 남이 취소 몇 번으로 그 주소의
 * 예산을 써 버려, 그 사람의 진짜 팀이 초대하지 못한다.
 */
@ConfigurationProperties(prefix = "invitation.rate-limit")
data class InvitationRateLimitProperties(
    /** 한 사람이 [window] 안에 만들 수 있는 초대 수. 워크스페이스를 새로 만들어 우회하는 것도 여기서 막힌다. */
    val perInviter: Int = 30,
    /** 한 사람이 같은 주소로 [window] 안에 만들 수 있는 초대 수. */
    val perInviterInvitee: Int = 3,
    /** 한 주소가 [window] 안에 받을 수 있는 초대 수. 모든 워크스페이스·초대자를 합산한다. */
    val perInvitee: Int = 10,
    val window: Duration = Duration.ofDays(1),
) {
    fun isExceeded(byInviter: Long, byInviterForInvitee: Long, forInvitee: Long): Boolean =
        byInviter >= perInviter || byInviterForInvitee >= perInviterInvitee || forInvitee >= perInvitee
}
