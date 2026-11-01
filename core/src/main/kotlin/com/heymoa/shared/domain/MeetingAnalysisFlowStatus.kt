package com.heymoa.shared.domain

/** 회의 뒤 분석 흐름에서 노트가 어디에 있나. 칼럼으로 저장하지 않고 조회 때 원본 사실에서 계산한다. */
enum class MeetingAnalysisFlowStatus {
    /** 구형 분석 결과가 있는 지난 노트. 새 흐름을 타지 않는다. */
    NOT_APPLICABLE,

    /** 회의가 끝나기 전이거나, 끝났지만 녹음 봉인·발화 반영이 아직 끝나지 않아 분석 입력이 준비되지 않은 중. */
    DIARIZING,

    /**
     * 분석을 요청해야 하는데 요청 행이 없다. 회의 시작자가 요청할 수 있다. 종료 직후 자동 요청이 행을 만들기까지의
     * 짧은 틈(`analysis.auto-request-grace`)은 여기가 아니라 [ANALYZING] 이다.
     */
    NOT_REQUESTED,

    /** 최신 분석 요청의 콜백을 기다리는 중. 종료 직후 자동 요청이 곧 만들어질 틈도 포함한다. */
    ANALYZING,

    /** 분석이나 화자 분리가 실패했거나 콜백이 상한 안에 오지 않았다. 회의 시작자가 다시 요청할 수 있다. */
    ANALYSIS_FAILED,

    /** 분석이 성공해 검토본을 고칠 수 있다. */
    REVIEWABLE,

    /** 검토본을 확정했다. */
    CONFIRMED,
}
