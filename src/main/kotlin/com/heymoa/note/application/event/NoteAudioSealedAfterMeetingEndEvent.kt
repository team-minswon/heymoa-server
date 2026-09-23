package com.heymoa.note.application.event

/** 종료 이후 스트림의 오디오 정산이 끝났다. 뒤늦은 업로드도 이 계기로 후속 작업을 다시 판정한다. */
data class NoteAudioSealedAfterMeetingEndEvent(val noteId: String)
