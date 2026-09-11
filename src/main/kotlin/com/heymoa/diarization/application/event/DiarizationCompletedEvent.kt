package com.heymoa.diarization.application.event

/** 화자 분리 결과를 성공으로 저장했다. 커밋 뒤 회의 분석을 요청하는 계기다. 실패로 끝난 화자 분리는 내지 않는다. */
data class DiarizationCompletedEvent(val noteId: String)
