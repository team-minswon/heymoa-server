package com.heymoa.analysis.domain

/** 화면에 보이는 영역 하나의 진행. [SKIPPED] 는 화자 분리가 실패했거나 없어 담당 요청을 보내지 않은 것이다. */
enum class MeetingAnalysisRegionState { PENDING, SUCCEEDED, FAILED, SKIPPED }
