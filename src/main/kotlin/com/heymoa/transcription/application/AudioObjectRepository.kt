package com.heymoa.transcription.application

import com.heymoa.transcription.domain.AudioObject

interface AudioObjectRepository {
    fun save(audioObject: AudioObject): AudioObject

    /** 재시작 뒤에도 순번이 안 겹치게 저장된 값에서 이어 붙인다. 없으면 0 부터다. */
    fun nextObjectSeq(transcriptionSessionId: String): Int

    /** 이 노트에 적재된 소리가 하나라도 있나. 회의 종료가 「소리 없음」을 잘못 판정하지 않게 본다. */
    fun existsByNoteId(noteId: String): Boolean

    /** 캡처 순서로. 공백 유도가 이 순서로 훑는다. */
    fun findAllByNoteIdOrderByCapture(noteId: String): List<AudioObject>
}
