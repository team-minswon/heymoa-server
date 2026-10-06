package com.heymoa.analysis.application

import com.heymoa.analysis.domain.MeetingAnalysisFlowStatus

/** 화자 분리 잡의 상태. 잡이 없는 것과 아직 도는 것을 가른다 — 도는 중이면 분석을 요청할 수 없다. */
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
        hasUnsealedEndedSession: () -> Boolean,
        diarization: () -> DiarizationProgress,
        noteEnded: () -> Boolean,
        waitsForDiarization: Boolean = true,
    ): MeetingAnalysisFlowStatus {
        if (hasLegacyResult()) return MeetingAnalysisFlowStatus.NOT_APPLICABLE
        if (confirmed()) return MeetingAnalysisFlowStatus.CONFIRMED
        latestRequestStatus()?.let { return it }
        if (hasUnsealedEndedSession()) return MeetingAnalysisFlowStatus.DIARIZING
        // 두 단계 요청에서는 요청 A 가 화자 분리를 기다리지 않습니다. 화자 분리는 담당 영역의 진행으로만 드러납니다
        if (!waitsForDiarization) {
            return if (noteEnded()) MeetingAnalysisFlowStatus.NOT_REQUESTED else MeetingAnalysisFlowStatus.DIARIZING
        }
        val progress = diarization()
        if (progress == DiarizationProgress.FAILED) return MeetingAnalysisFlowStatus.ANALYSIS_FAILED
        val diarized = progress == DiarizationProgress.ABSENT || progress == DiarizationProgress.SUCCEEDED
        return if (noteEnded() &&
            diarized
        ) {
            MeetingAnalysisFlowStatus.NOT_REQUESTED
        } else {
            MeetingAnalysisFlowStatus.DIARIZING
        }
    }
}
