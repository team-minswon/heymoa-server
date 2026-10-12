package com.heymoa.note.application.dto

import java.time.Instant

/** 끝난 노트와 그 회의가 시작한 시각입니다. */
data class EndedNoteProjection(val noteId: String, val startedAt: Instant)
