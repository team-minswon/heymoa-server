package com.heymoa.note.presentation.api.dto

import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "노트 목록")
data class NoteListResponse(val notes: List<NoteResponse>)
