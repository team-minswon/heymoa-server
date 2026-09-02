package com.heymoa.contextclassification.application.dto

import com.querydsl.core.annotations.QueryProjection

data class NoteTranscriptStateProjection @QueryProjection constructor(val meetingEnded: Boolean, val maxSequence: Long)
