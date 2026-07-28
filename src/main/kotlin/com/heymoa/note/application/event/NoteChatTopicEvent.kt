package com.heymoa.note.application.event

data class NoteChatStreamEvent(override val noteId: String, val name: String, val data: String) : NoteTopicEvent

data class NoteChatLockEvent(override val noteId: String, val chatId: String, val lockedByUserId: String?) :
    NoteTopicEvent
