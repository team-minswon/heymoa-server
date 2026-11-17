package com.heymoa.transcription.application

import com.heymoa.transcription.application.dto.NoteTranscript

/** 읽기 전용이고 부르는 쪽의 트랜잭션에 참여합니다. */
fun interface TranscriptDiarizationReader {
    fun of(noteId: String): NoteTranscript.Diarization
}
