package com.heymoa.diarization.application.event

/**
 * 화자 분리가 실패로 확인 대기에 들어갔다 (APP-1331). 분석 흐름의 담당 영역이 대기에서 건너뜀으로 바뀌는 계기라 커밋 뒤
 * 이벤트 스트림 힌트로 나간다. 업체 실패·합본 계획 없음·시한 넘김·조립 중 인터럽트가 모두 여기로 온다.
 */
data class DiarizationFailedEvent(val noteId: String)
