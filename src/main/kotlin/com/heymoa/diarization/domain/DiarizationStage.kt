package com.heymoa.diarization.domain

/**
 * 화자 분리가 **어디까지 갔나** (APP-419).
 *
 * 결과([DiarizationOutcome])와 **두 열로 가른다.** 한 열이면 「업체가 실패했지만 확인
 * 대기까지 왔다」를 적을 자리가 없고, 그러면 **실패했다는 사실이 사라진다.**
 *
 * ```
 * READY → ASSEMBLING → SUBMITTED → AWAITING_REVIEW → CONFIRMED
 *              ↓            ↓
 *        AWAITING_REVIEW (조립·업체 실패도 여기로 온다)
 * ```
 */
enum class DiarizationStage {
    /** 봉인은 끝났고 아직 아무도 안 집었다. */
    READY,

    /** 조각을 잇는 중. lease 가 걸려 있다. */
    ASSEMBLING,

    /** 업체에 보냈다. `provider_job_id` 가 반드시 있다. */
    SUBMITTED,

    /**
     * 사람이 이름을 달 차례. **화자가 없어도 여기 온다.**
     *
     * ⚠️ **지연 지표·알람에서 뺀다.** 사람을 기다리는 상태라, 안 그러면 사용자가 안
     * 들어온 회의가 전부 장애로 잡힌다.
     */
    AWAITING_REVIEW,

    /** 이름을 달았거나 건너뛰었다. */
    CONFIRMED,
    ;

    /** 여기서 더 갈 데가 없나. 워치독이 건너뛸지 판단한다. */
    fun isTerminal(): Boolean = this == CONFIRMED
}
