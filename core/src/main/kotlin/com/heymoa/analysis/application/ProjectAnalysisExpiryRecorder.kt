package com.heymoa.analysis.application

import java.time.Instant

/**
 * 프로젝트 분석 요청의 만료 기록을 프로젝트가 맡게 하는 포트입니다. 분석이 소유하고 구현은 프로젝트가 가집니다.
 * 회의 몫과 따로, 프로젝트마다 자기 트랜잭션에서 프로젝트 → 요청 행 순서로 잠급니다(APP-1397).
 */
interface ProjectAnalysisExpiryRecorder {
    /** 새로 적은 행 수. 수명주기 로그는 구현이 남긴다. */
    fun record(now: Instant): Int
}
