package com.heymoa.transcription.application

import com.heymoa.transcription.application.dto.NoteTranscript

/**
 * 전사 조회에 실을 화자 분리 정보를 얻는 포트 (APP-967). 전사가 소유하고 `diarization` 이 구현한다.
 * 읽기 전용이고 부르는 쪽의 트랜잭션에 참여한다.
 */
fun interface TranscriptDiarizationReader {
    fun of(noteId: String): NoteTranscript.Diarization
}
