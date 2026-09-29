package com.heymoa.diarization.application.event

/** 화자 분리 잡 행이 만들어졌다. 커밋된 뒤에 조립을 깨우는 데 쓴다 (APP-749). */
data class DiarizationJobCreatedEvent(val noteId: String, val jobId: String)
