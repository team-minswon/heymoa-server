package com.heymoa.shared.domain

/** 값을 싣지 않는 힌트입니다. 롤링 배포 중 신구 인스턴스가 같은 채널을 읽으므로 필드는 받는 쪽이 없어도 되게(기본값으로) 더합니다. */
sealed interface UserEventHint {
    val name: String
    val scope: Scope

    val data: Map<String, Any>

    sealed interface Scope {
        data class Workspace(val workspaceId: String) : Scope

        data class User(val userId: String) : Scope
    }

    data class NoteChanged(val workspaceId: String, val noteId: String, val aspects: Set<NoteChangeAspect>) :
        UserEventHint {
        init {
            require(aspects.isNotEmpty()) { "바뀐 면이 하나는 있어야 합니다." }
        }

        override val name get() = NOTE_CHANGED
        override val scope get() = Scope.Workspace(workspaceId)
        override val data
            get() = mapOf(
                "workspaceId" to workspaceId,
                "noteId" to noteId,
                "aspects" to aspects.map { it.wire }.sorted(),
            )
    }

    data class NotesChanged(val workspaceId: String, val projectId: String?) : UserEventHint {
        override val name get() = NOTES_CHANGED
        override val scope get() = Scope.Workspace(workspaceId)
        override val data
            get() = buildMap {
                put("workspaceId", workspaceId)
                projectId?.let { put("projectId", it) }
            }
    }

    data class ChatsChanged(val userId: String, val workspaceId: String) : UserEventHint {
        override val name get() = CHATS_CHANGED
        override val scope get() = Scope.User(userId)
        override val data get() = mapOf("workspaceId" to workspaceId)
    }

    data class NotificationsChanged(val userId: String) : UserEventHint {
        override val name get() = NOTIFICATIONS_CHANGED
        override val scope get() = Scope.User(userId)
        override val data get() = emptyMap<String, Any>()
    }

    data class MembershipChanged(val userId: String, val workspaceId: String) : UserEventHint {
        override val name get() = MEMBERSHIP_CHANGED
        override val scope get() = Scope.User(userId)
        override val data get() = mapOf("workspaceId" to workspaceId)
    }

    companion object {
        const val NOTE_CHANGED = "note.changed"
        const val NOTES_CHANGED = "notes.changed"
        const val CHATS_CHANGED = "chats.changed"
        const val NOTIFICATIONS_CHANGED = "notifications.changed"
        const val MEMBERSHIP_CHANGED = "membership.changed"

        val NAMES = listOf(NOTE_CHANGED, NOTES_CHANGED, CHATS_CHANGED, NOTIFICATIONS_CHANGED, MEMBERSHIP_CHANGED)

        const val CHANNEL_PREFIX = "heymoa:hint:"
        const val WORKSPACE_CHANNEL_PREFIX = "${CHANNEL_PREFIX}ws:"
        const val USER_CHANNEL_PREFIX = "${CHANNEL_PREFIX}user:"

        fun channel(scope: Scope): String = when (scope) {
            is Scope.Workspace -> "$WORKSPACE_CHANNEL_PREFIX${scope.workspaceId}"
            is Scope.User -> "$USER_CHANNEL_PREFIX${scope.userId}"
        }
    }
}

enum class NoteChangeAspect(val wire: String) {
    MEETING("meeting"),
    ANALYSIS("analysis"),
    TRANSCRIPT("transcript"),
    AGENDAS("agendas"),
    REVIEW("review"),
}
