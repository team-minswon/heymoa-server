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
    /** 메일 접수 틱 하나가 접수하는 행 수 상한(리마인더·안내 각각). 근거 없는 제안값이다 — 시험 모드 결과로 조정한다. */
    val intakePerTick: Int = 20,
    /** 사용자당 하루(KST) 메일 상한. 리마인더와 자동 종료 안내를 함께 센다. 근거 없는 제안값이다. */
    val dailyMailCap: Int = 3,
    /** 자동 종료 틱 하나가 종료하는 노트 수 상한. */
    val autoEndPerTick: Int = 10,
    /**
     * 접수 표식이 이만큼 지나도 소비되지 않은 행을 `delivery_failed` 로 마감한다. 큐 가시성 120초 × 3번 수신(그 뒤 DLQ)보다
     * 넉넉히 길어야 정상 재배달 중인 메시지를 마감하지 않는다.
     */
    val queueRetryDeadline: Duration = Duration.ofMinutes(15),
    /** 소비 때 기능이 꺼져 있었던(또는 허용 목록 밖) 행을 다시 접수할 때까지 기다리는 시간. */
    val featureOffRetry: Duration = Duration.ofHours(1),
    /** 자동 종료 직전 이 시간 안에 세션(READY 포함)이 만들어졌으면 그 생성 시각 + 이만큼으로 기한을 한 번 미룬다(완충). */
    val autoEndGrace: Duration = Duration.ofHours(24),
    /** 자동 종료한 뒤 이만큼 지나도 분석 요청이 없는 노트를 센다(경보). 값은 시험 모드 뒤 정한다. */
    val autoEndAnalysisAlertAfter: Duration = Duration.ofHours(2),
) {
    init {
        require(minUtterances >= 0 && reminderBusinessDays > 0 && autoEndBusinessDays >= reminderBusinessDays)
        require(eligibleSinceBusinessDays >= 0 && sendWindowStart.isBefore(sendWindowEnd))
        require(intakePerTick > 0 && dailyMailCap > 0 && autoEndPerTick > 0)
    }

    /** 허용 목록이 비어 있으면 전체다. */
    fun allows(workspaceId: String): Boolean = workspaces.isEmpty() || workspaceId in workspaces

    data class FlagDefaults(
        val reminderProduce: Boolean = false,
        val reminderConsume: Boolean = false,
        val autoEndExecute: Boolean = false,
        /** 「검토할 결과가 준비되었습니다」 알림 생산. 호환 reader 가 모든 인스턴스에 나가고 그리는 web 이 배포된 뒤에 켠다 */
        val analysisReadyProduce: Boolean = false,
    )
}
