package com.heymoa.analysis.application

import com.heymoa.shared.domain.MeetingAnalysisFlowStatus

/** 화자 분리 잡의 상태. 잡이 없는 것과 아직 도는 것을 가른다 — 담당 영역(요청 B)의 진행을 정한다. */
enum class DiarizationProgress { ABSENT, RUNNING, SUCCEEDED, FAILED }

/**
 * 흐름 상태를 정하는 사다리. 위에서부터 읽어 처음 맞는 것이 상태다.
 *
 * 사실은 값이 아니라 람다로 받는다. 각 사실이 서로 다른 조회라, 앞에서 정해지면 뒤를 조회하지 않아야 한다.
 */
object FlowLadder {
    fun decide(
        hasLegacyResult: () -> Boolean,
        confirmed: () -> Boolean,
        latestRequestStatus: () -> MeetingAnalysisFlowStatus?,
        noteEnded: () -> Boolean,
        inputPending: () -> Boolean,
        inAutoRequestGrace: () -> Boolean,
    ): MeetingAnalysisFlowStatus {
        if (hasLegacyResult()) return MeetingAnalysisFlowStatus.NOT_APPLICABLE
        if (confirmed()) return MeetingAnalysisFlowStatus.CONFIRMED
        latestRequestStatus()?.let { return it }
        // 요청 A 는 화자 분리를 기다리지 않습니다. 화자 분리는 담당 영역의 진행으로만 드러납니다
        if (!noteEnded()) return MeetingAnalysisFlowStatus.DIARIZING
        // 봉인·반영이 끝나기 전입니다. 자동 요청이 기다리는 동안 요청 전이라고 말하면 화면이 직접 요청 버튼을 내놓고,
        // 그 요청은 덮이지 않은 본문을 굳혀 실패합니다([CheckMeetingAnalysisInputHandler])
        if (inputPending()) return MeetingAnalysisFlowStatus.DIARIZING
        // 종료 직후 자동 요청이 행을 만들기 전의 틈입니다. 요청 전이라고 말하면 화면이 직접 요청 버튼을 내놓습니다
        return if (inAutoRequestGrace()) {
            MeetingAnalysisFlowStatus.ANALYZING
        } else {
            MeetingAnalysisFlowStatus.NOT_REQUESTED
        }
    }
}
