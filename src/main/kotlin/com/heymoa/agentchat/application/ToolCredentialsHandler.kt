package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.ToolCredentialsResult
import com.heymoa.integration.application.GetToolAccessTokenHandler
import com.heymoa.integration.domain.ToolProvider
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.project.application.ProjectRepository
import org.springframework.stereotype.Component

/** 워크스페이스에 연동된 도구들의 단기 access token을 provider별로 모은다 (기획 v2: 워크스페이스 자산). */
@Component
class ToolCredentialsHandler(
    private val getToolAccessTokenHandler: GetToolAccessTokenHandler,
    private val noteAccessHandler: NoteAccessHandler,
    private val projectRepository: ProjectRepository,
) {
    fun buildForWorkspace(workspaceId: String?): ToolCredentialsResult {
        if (workspaceId == null) return ToolCredentialsResult(emptyMap())
        val credentials = ToolProvider.entries.mapNotNull { provider ->
            getToolAccessTokenHandler.invoke(workspaceId, provider)?.let { credentialKey(provider) to it }
        }.toMap()
        return ToolCredentialsResult(credentials)
    }

    /**
     * 노트 → 프로젝트 → 워크스페이스로 도출해 크리덴셜을 만든다.
     * 채팅 소유권과 별개로 현재 워크스페이스 멤버십을 재검증한다 —
     * 워크스페이스에서 제거된 유저가 남은 채팅으로 워크스페이스 토큰을 받으면 안 된다.
     * noteId가 없는 채팅(워크스페이스 스코프)은 APP-106에서 agent_chats에 workspaceId가 생기기 전까지 빈 값.
     */
    fun buildForNote(userId: String, noteId: String?): ToolCredentialsResult {
        val workspaceId = noteId
            ?.let { noteAccessHandler.requireNoteMember(userId, it) }
            ?.let { projectRepository.findById(it.projectId) }
            ?.workspaceId
        return buildForWorkspace(workspaceId)
    }

    private fun credentialKey(provider: ToolProvider): String = provider.name.lowercase()
}
