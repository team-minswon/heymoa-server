package com.heymoa.workspace.application

import java.time.Instant

/**
 * 워크스페이스 삭제가 노트를 지우는 자리(PRO-69, APP-1380). 노트가 워크스페이스보다 높은 층이라 노트 쪽이 구현한다. 사람 권한을
 * 보지 않는 시스템 삭제이고, 노트마다 부르는 쪽이 트랜잭션을 나눈다.
 */
interface WorkspaceNoteDeletionPort {
    /** 이 워크스페이스에 남은 노트 하나(id 순). 없으면 null. */
    fun nextNoteId(workspaceId: String): String?

    /** 지운다. 그사이 지워졌으면 아무것도 안 한다. */
    fun delete(noteId: String, requestedBy: String)
}

/**
 * 워크스페이스 삭제·탈퇴가 여러 도메인의 행을 읽고 지우는 자리(PRO-69). 영속 모듈이 표 이름으로 한다 — 워크스페이스는 위임·
 * 연동·전사보다 낮은 층이라 그 도메인을 import 하지 않는다. 채팅만은 대화를 지우는 길이 하나라 포트로 지운다(APP-1415). 삭제 순서와 남기는 것은 구현의 KDoc 이 정본이다.
 */
interface WorkspaceDeletionStorePort {
    /** 이 워크스페이스의 노트에 열린 전사 세션(READY·ACTIVE)이 있나. */
    fun hasOpenRecording(workspaceId: String): Boolean

    /** 이 사용자가 연 전사 세션이 어느 워크스페이스에서든 열려 있나. */
    fun hasOpenRecordingBy(userId: String): Boolean

    /** 이 사용자가 이 워크스페이스에서 연 전사 세션이 열려 있나(나가기, APP-1420). */
    fun hasOpenRecordingBy(userId: String, workspaceId: String): Boolean

    /** 이 워크스페이스 노트의 중지 회의 후속(리마인더·자동 종료)을 지운다. 삭제 중에 메일·자동 종료가 돌지 않게. */
    fun cancelPausedMeetingFollowups(workspaceId: String): Int

    /** 프로젝트를 id 순으로 잠그고 id 를 돌려준다. 노트 생성(`FOR SHARE`)이 그 뒤에 줄 선다. */
    fun lockProjectIds(workspaceId: String): List<String>

    fun hasNotes(workspaceId: String): Boolean

    /**
     * 노트가 모두 지워진 뒤 나머지 전부와 워크스페이스 행을 지운다. 멤버·초대·용어·게스트는 FK CASCADE 다. 채팅은 부르는 쪽이
     * 먼저 `AgentChatPurgePort` 로 지운다.
     */
    fun purge(workspaceId: String)

    /** [since] 전부터 DELETING 인데 진행 중인 WORKSPACE_DELETED 아웃박스 행이 없는 워크스페이스. */
    fun stalledDeletions(since: Instant): List<String>

    /** DELETING 워크스페이스 수와 가장 오래된 진입 시각. */
    fun deletingStats(): DeletingStats

    data class DeletingStats(val count: Long, val oldestSince: Instant?)
}
