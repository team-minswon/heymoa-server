package com.heymoa.analysis.application

import java.time.Instant

/**
 * 프로젝트 분석 요청의 만료 기록을 프로젝트가 맡게 하는 포트입니다. 분석이 소유하고 구현은 프로젝트가 가집니다.
 * [RecordExpiredAnalysisRequestsHandler] 의 트랜잭션에 참여하므로 회의 몫과 같은 커밋에 묶입니다.
 */
interface ProjectAnalysisExpiryRecorder {
    /** 새로 적은 행 수. 수명주기 로그는 구현이 남긴다. */
    fun record(now: Instant): Int
}
