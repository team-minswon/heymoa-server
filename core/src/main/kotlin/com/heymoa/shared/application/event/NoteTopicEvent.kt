package com.heymoa.shared.application.event

/** 노트 토픽으로 나가는 이벤트의 기반 타입입니다. 노트 토픽 리스너가 이 타입으로 받습니다. */
interface NoteTopicEvent {
    val noteId: String
}
