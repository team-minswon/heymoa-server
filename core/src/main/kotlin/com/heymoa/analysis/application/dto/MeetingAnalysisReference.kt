package com.heymoa.analysis.application.dto

/** 분석 결과가 가리키는 원장 명제의 판. 요청이 원장 명제만 싣으므로 결과 참조도 이것뿐이다. */
data class MeetingAnalysisReference(val proposalId: String, val revision: Long)
