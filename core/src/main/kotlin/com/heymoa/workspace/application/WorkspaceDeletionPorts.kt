package com.heymoa.workspace.application

import java.time.Instant

interface WorkspaceNoteDeletionPort {
    /** 이 워크스페이스에 남은 노트 하나(id 순)입니다. 없으면 null 입니다. */
    fun nextNoteId(workspaceId: String): String?

    fun delete(noteId: String, requestedBy: String)
}

interface WorkspaceDeletionStorePort {
    fun hasOpenRecording(workspaceId: String): Boolean

    fun hasOpenRecordingBy(userId: String): Boolean

    fun hasOpenRecordingBy(userId: String, workspaceId: String): Boolean

    fun cancelPausedMeetingFollowups(workspaceId: String): Int

    fun lockProjectIds(workspaceId: String): List<String>

    fun hasNotes(workspaceId: String): Boolean

    fun purge(workspaceId: String)

    fun stalledDeletions(since: Instant): List<String>

    fun deletingStats(): DeletingStats

    data class DeletingStats(val count: Long, val oldestSince: Instant?)
}
