package com.heymoa.transcription.application

import com.heymoa.transcription.domain.AudioObject

interface AudioObjectRepository {
    fun save(audioObject: AudioObject): AudioObject

    /** 재시작 뒤에도 순번이 안 겹치게 저장된 값에서 이어 붙인다. 없으면 0 부터다. */
    fun nextObjectSeq(transcriptionSessionId: String): Int

    /** 캡처 순서로. 공백 유도가 이 순서로 훑는다. */
    fun findAllByNoteIdOrderByCapture(noteId: String): List<AudioObject>
}
