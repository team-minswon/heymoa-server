package com.heymoa.note.presentation.api.dto

import com.heymoa.note.application.dto.NoteProjection
import com.heymoa.note.application.dto.NoteResult
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant

@Schema(description = "노트 정보")
data class NoteResponse(
    @field:Schema(description = "노트 ID", example = "0HZX2K7M9Q4AB")
    val noteId: String,
    @field:Schema(description = "프로젝트 ID", example = "0HZX2K7M9Q4AC")
    val projectId: String,
    @field:Schema(description = "노트 제목", example = "주간 회의")
    val title: String,
    @field:Schema(description = "생성 시각")
    val createdAt: Instant,
    @field:Schema(description = "수정 시각")
    val updatedAt: Instant,
) {
    companion object {
        fun from(result: NoteResult): NoteResponse = NoteResponse(
            result.noteId,
            result.projectId,
            result.title,
            result.createdAt,
            result.updatedAt,
        )

        fun from(projection: NoteProjection): NoteResponse = NoteResponse(
            projection.noteId,
            projection.projectId,
            projection.title,
            projection.createdAt,
            projection.updatedAt,
        )
    }
}
