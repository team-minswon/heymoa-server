package com.heymoa.shared.infra

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration
import java.time.LocalTime

/**
 * 중지 회의 후속 조치 설정 (PRO-67). 최상위 `email:`(모든 메일 발송 on/off)과 섞이지 않게 `meeting-followup` 아래 둔다.
 *
 * 켜짐 값은 여기가 아니라 DB 운영 플래그 표(`followup_operational_flags`)가 정본이다. [flagDefaults] 는 표에 행이 없을 때의
 * 기본값일 뿐이고, 환경 변수를 바꾸려면 배포가 필요하므로 끄기 수단이 못 된다. 기본값은 모두 꺼짐이다.
 */
@ConfigurationProperties("meeting-followup")
data class MeetingFollowupProperties(
    /** 참이면 행을 만들지 않고 후보·기한 계산을 운영자 로그와 지표로만 남긴다. 켤 때 실수로 행이 쌓이지 않게 기본이 참이다. */
    val dryRun: Boolean = true,
    /** 허용 목록(워크스페이스 id). 비어 있으면 전체다. 목록 밖 노트는 후보로 읽지 않는다. */
    val workspaces: Set<String> = emptySet(),
    /** 이보다 발화가 적은 회의는 후보에서 뺀다. 제안값이다 — 시험 모드의 발화량 분포를 보고 사람이 정한다. */
    val minUtterances: Int = 10,
    val reminderBusinessDays: Int = 1,
    val autoEndBusinessDays: Int = 3,
    /** `eligible_since` 를 처음 실제로 켠 시각의 몇 영업일 전으로 잡을지. */
    val eligibleSinceBusinessDays: Int = 3,
    /** 발송 허용 시간 [sendWindowStart] 이상 [sendWindowEnd] 미만(KST). 밖이면 다음 영업일 [deferredSendTime] 이다. */
    val sendWindowStart: LocalTime = LocalTime.of(9, 0),
    val sendWindowEnd: LocalTime = LocalTime.of(19, 0),
    val deferredSendTime: LocalTime = LocalTime.of(10, 0),
    /** 시험 모드가 「재개 충돌률」을 셀 때 거슬러 보는 기간. */
    val dryRunLookback: Duration = Duration.ofDays(90),
    val flagDefaults: FlagDefaults = FlagDefaults(),
) {
    init {
        require(minUtterances >= 0 && reminderBusinessDays > 0 && autoEndBusinessDays >= reminderBusinessDays)
        require(eligibleSinceBusinessDays >= 0 && sendWindowStart.isBefore(sendWindowEnd))
    }

    data class FlagDefaults(
        val reminderProduce: Boolean = false,
        val reminderConsume: Boolean = false,
        val autoEndExecute: Boolean = false,
    )
}
