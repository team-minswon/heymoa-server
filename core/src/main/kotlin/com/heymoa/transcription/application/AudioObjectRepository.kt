package com.heymoa.transcription.application

import com.heymoa.transcription.domain.AudioObject

interface AudioObjectRepository {
    fun save(audioObject: AudioObject): AudioObject

    /** 이 세션의 캡처 원점입니다. 없으면 null 입니다. */
    fun captureOriginSamples(transcriptionSessionId: String): Long?

    fun findAllBySessionId(transcriptionSessionId: String): List<AudioObject>

    fun existsByNoteId(noteId: String): Boolean

    fun findAllByNoteIdOrderByCapture(noteId: String): List<AudioObject>
}
