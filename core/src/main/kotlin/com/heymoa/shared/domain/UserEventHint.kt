package com.heymoa.shared.domain

/**
 * 사용자 단위 이벤트 스트림(`GET /v1/events`)으로 나가는 힌트 (APP-1331, PRO-67-I01).
 *
 * **무엇이 바뀌었는지만 알리고 값을 싣지 않는다.** 받은 쪽은 REST 를 다시 읽어 수렴한다(ADR-0018). 순서와 전달을 보장하지
 * 않으며 유실은 재연결 때의 전체 다시 읽기와 안전망 폴링이 메운다. 모르는 이름과 필드는 양쪽 모두 무시하므로, 필드를 더할
 * 때는 받는 쪽이 없어도 되게(기본값으로) 더한다 — 롤링 배포 중 신구 인스턴스가 같은 채널을 읽는다.
 *
 * [scope] 가 받는 사람을 정한다. 워크스페이스 힌트는 그 워크스페이스 멤버 전원, 사용자 힌트는 그 사용자의 연결만이다.
 */
sealed interface UserEventHint {
    /** SSE `event:` 이름. */
    val name: String
    val scope: Scope

    /** SSE `data:` 에 실릴 값. id 와 이름뿐이다. */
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

    /** 노트 목록 행이 바뀌었다(APP-1343). [projectId] 가 없으면 워크스페이스 전체 목록을 다시 읽는다. */
    data class NotesChanged(val workspaceId: String, val projectId: String?) : UserEventHint {
        override val name get() = NOTES_CHANGED
        override val scope get() = Scope.Workspace(workspaceId)
        override val data
            get() = buildMap {
                put("workspaceId", workspaceId)
                projectId?.let { put("projectId", it) }
            }
    }

    /** 그 사용자의 채팅 목록이 바뀌었다(APP-1343). 채팅은 주인만 보므로 사용자 힌트다. */
    data class ChatsChanged(val userId: String, val workspaceId: String) : UserEventHint {
        override val name get() = CHATS_CHANGED
        override val scope get() = Scope.User(userId)
        override val data get() = mapOf("workspaceId" to workspaceId)
    }

    /** 알림 목록·안 읽은 개수가 바뀌었다(APP-1343). */
    data class NotificationsChanged(val userId: String) : UserEventHint {
        override val name get() = NOTIFICATIONS_CHANGED
        override val scope get() = Scope.User(userId)
        override val data get() = emptyMap<String, Any>()
    }

    /**
     * 그 사용자의 워크스페이스 멤버십이 바뀌었다(APP-1343) — 추가·역할 변경·이탈·추방. 받는 인스턴스는 그 사용자 연결의 허용
     * 워크스페이스를 곧바로 다시 계산한다(정본은 주기적 재확인). 추방된 워크스페이스의 것이어도 그 사용자에게는 전달한다.
     */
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

        /** 이 서버가 내는 힌트 이름 전부. 지표 라벨을 0 으로 먼저 더하는 데 쓴다. */
        val NAMES = listOf(NOTE_CHANGED, NOTES_CHANGED, CHATS_CHANGED, NOTIFICATIONS_CHANGED, MEMBERSHIP_CHANGED)

        /**
         * Valkey 채널. 발행기(infra)와 인스턴스당 구독자(api)가 같은 이름을 써야 해서 여기 둔다. 구독자는 접두 패턴 하나로 둘 다
         * 받고 채널 이름으로 받는 사람을 가른다. 메시지 본문은 `{"name": …, "data": {…}}` 이다.
         */
        const val CHANNEL_PREFIX = "heymoa:hint:"
        const val WORKSPACE_CHANNEL_PREFIX = "${CHANNEL_PREFIX}ws:"
        const val USER_CHANNEL_PREFIX = "${CHANNEL_PREFIX}user:"

        fun channel(scope: Scope): String = when (scope) {
            is Scope.Workspace -> "$WORKSPACE_CHANNEL_PREFIX${scope.workspaceId}"
            is Scope.User -> "$USER_CHANNEL_PREFIX${scope.userId}"
        }
    }
}

/** `note.changed` 의 `aspects`. 이 프로젝트가 쓰는 것은 [MEETING]·[ANALYSIS] 이고 나머지는 이름만 예약한다. */
enum class NoteChangeAspect(val wire: String) {
    MEETING("meeting"),
    ANALYSIS("analysis"),
    TRANSCRIPT("transcript"),
    AGENDAS("agendas"),
    REVIEW("review"),
}
