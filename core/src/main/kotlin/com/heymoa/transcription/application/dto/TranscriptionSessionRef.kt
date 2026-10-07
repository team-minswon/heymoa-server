package com.heymoa.transcription.application.dto

/** 잠그기 전에 엔티티를 싣지 않으려고 id 만 뜬다. 엔티티로 뜨면 잠근 뒤 재조회가 그 스냅샷을 돌려준다. */
data class TranscriptionSessionRef(val sessionId: String, val noteId: String)
