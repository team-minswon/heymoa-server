package com.heymoa.contextclassification.application.dto

/** apply 가 run 을 끝냈다. 커밋 뒤 발행 스위퍼를 깨우는 신호이고 payload 는 없다 — 스위퍼가 원장에서 읽는다. */
data class TranscriptAnalysisRunCompletedEvent(val noteId: String, val runId: String)
