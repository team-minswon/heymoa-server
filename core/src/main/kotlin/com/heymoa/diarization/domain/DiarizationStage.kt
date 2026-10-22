package com.heymoa.diarization.domain

/**
 * 화자 분리가 **어디까지 갔나** (APP-419).
 *
 * 결과([DiarizationOutcome])와 **두 열로 가른다.** 한 열이면 「업체가 실패했지만 확인
 * 대기까지 왔다」를 적을 자리가 없고, 그러면 **실패했다는 사실이 사라진다.**
 *
 * ```
 * READY → ASSEMBLING → SUBMITTING → SUBMITTED → AWAITING_REVIEW → CONFIRMED
 *              ↓            ↓             ↓
 *        AWAITING_REVIEW (조립·업체 실패도 여기로 온다)
 * ```
 */
enum class DiarizationStage {
    /** 봉인은 끝났고 아직 아무도 안 집었다. */
    READY,

    /** 조각을 잇는 중. lease 가 걸려 있다. */
    ASSEMBLING,

    /**
     * 업체에 보내는 중. lease 가 걸려 있고 합본이 있다 (APP-1390).
     *
     * 업체 호출 **직전에 잡 행을 잠근 짧은 트랜잭션에서** 여기로 옮긴다. 노트 삭제는 CASCADE 로 잡 행을 지우려면 이 잠금을 기다리므로,
     * 둘은 「제출 시작 → 삭제」(이미 낸 회의를 지운 것과 같다) 아니면 「삭제 → 제출 안 함」으로만 끝난다. 삭제가 커밋된 뒤에 새 제출이
     * 시작되는 일은 없다. 종료 인터럽트도 이 단계를 보고 판정한다 — 여기면 업체가 받았을 수 있어 다시 내지 않고 실패로 마감한다(APP-757).
     * **집는 쿼리에 넣지 않는다.** lease 가 만료된 이 단계는 업체가 받았는지 모르므로 워치독이 실패로 마감한다.
     */
    SUBMITTING,

    /** 업체에 보냈다. `provider_job_id` 가 반드시 있다. */
    SUBMITTED,

    /**
     * 사람이 이름을 달 차례. **화자가 없어도 여기 온다.**
     *
     * ⚠️ **지연 지표·알람에서 뺀다.** 사람을 기다리는 상태라, 안 그러면 사용자가 안
     * 들어온 회의가 전부 장애로 잡힌다.
     */
    AWAITING_REVIEW,

    /**
     * 이름을 달았거나 건너뛰었다.
     *
     * ⚠️ **서버 코드가 여기로 옮기지 않는다** (APP-639 조사). [DiarizationJob.confirm] 호출자가
     * 0이고 `AssignNoteSpeakerService` 는 `DiarizationJob` 을 알지도 못한다. **빠진 배선이지
     * 죽은 설계가 아니다** — PRO-32 prd 가 「이름을 달 때 `speaker_assignments` 와 확정됨을
     * 같이 쓴다」로 정본을 적어 뒀다.
     *
     * 그래서 지우지 않았다. 지우면 **버그가 사양으로 굳고**, 「사람이 보고 안 달기로 했다」와
     * 「아무도 아직 안 왔다」를 가르는 유일한 열이 사라진다 — 건너뛰기는
     * `speaker_assignments` 행을 하나도 안 만든다.
     *
     * 값 자체는 실제로 쓰이고 있다. `heymoa-ai/infra/seed-pair.sh` 의 짝 실행 시드가 이 값을
     * 생 SQL 로 직접 넣는다. **DB CHECK 에서 빼면 그 시드가 죽는다.**
     */
    CONFIRMED,
    ;

    /**
     * 여기서 더 갈 데가 없나.
     *
     * **지금 부르는 곳이 없다.** 워치독이 쓴다고 적혀 있었는데 아니다 — `findStaleSubmitted`
     * 가 `stage = SUBMITTED` 로 직접 거른다. 위 [CONFIRMED] 배선이 생기면 그때 쓸 자리가 된다.
     */
    fun isTerminal(): Boolean = this == CONFIRMED
}
