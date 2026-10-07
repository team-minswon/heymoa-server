package com.heymoa.analysis.application.dto

/** 판 2 요청의 RELATIONS 가 실패로 종결되었습니다. 커밋 뒤 프로젝트 대비 재요청의 계기입니다. */
data class MeetingAnalysisRelationsFailedEvent(val noteId: String)
