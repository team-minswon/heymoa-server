package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.AgentScopeDeniedException
import com.heymoa.agentchat.domain.AgentScopeTarget
import com.heymoa.agentchat.domain.ScopeRefKind
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

private const val REASON_OTHER_WORKSPACE = "other_workspace"
private const val REASON_OUT_OF_SCOPE = "out_of_scope"

@Component
class AgentScopeHandler(
    private val messageRepository: AgentChatMessageRepository,
    private val scopeQueryDao: ScopeQueryDao,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun cardsOf(turnId: String): AgentScope? {
        val scope = messageRepository.findUserMessageByTurnId(turnId)?.scope.orEmpty()
        if (scope.isEmpty()) return null
        val notes = scope.filter { it.kind == ScopeRefKind.NOTE }.map { it.id }.toSet()
        val projects = scope.filter { it.kind == ScopeRefKind.PROJECT }.map { it.id }.toSet()
        return AgentScope(notes, projects, projects + scopeQueryDao.findProjectIdsOfNotes(notes))
    }

    fun resolve(
        turnId: String,
        workspaceId: String,
        target: AgentScopeTarget,
        targetIds: Collection<String>,
    ): ResolvedAgentScope {
        if (target == AgentScopeTarget.WORKSPACE || target == AgentScopeTarget.NONE) {
            return ResolvedAgentScope(workspaceId, null, emptySet())
        }
        val within = if (target == AgentScopeTarget.NOTE) {
            scopeQueryDao.findNotesWithin(workspaceId, targetIds)
        } else {
            scopeQueryDao.findProjectsWithin(workspaceId, targetIds)
        }
        return ResolvedAgentScope(workspaceId, cardsOf(turnId), within.map { it.id }.toSet())
    }

    fun require(turnId: String, workspaceId: String, target: AgentScopeTarget, targetId: String?, write: Boolean) =
        require(turnId, resolve(turnId, workspaceId, target, listOfNotNull(targetId)), target, targetId, write)

    fun require(
        turnId: String,
        resolved: ResolvedAgentScope,
        target: AgentScopeTarget,
        targetId: String?,
        write: Boolean,
    ) {
        if (target == AgentScopeTarget.NONE) return
        checkNotNull(targetId) { "범위 판정 대상 값이 없습니다: target=$target" }
        val inWorkspace = when (target) {
            AgentScopeTarget.WORKSPACE -> targetId == resolved.workspaceId
            else -> targetId in resolved.withinWorkspace
        }
        if (!inWorkspace) deny(turnId, target, targetId, REASON_OTHER_WORKSPACE)
        val cards = resolved.cards ?: return
        val allowed = when (target) {
            AgentScopeTarget.NOTE -> targetId in cards.notes || holdsNote(cards, targetId)
            AgentScopeTarget.PROJECT -> targetId in (if (write) cards.projects else cards.visibleProjects)
            AgentScopeTarget.TASK -> targetId in cards.visibleProjects
            AgentScopeTarget.WORKSPACE -> true
            AgentScopeTarget.NONE -> error("NONE 은 위에서 반환합니다")
        }
        if (!allowed) deny(turnId, target, targetId, REASON_OUT_OF_SCOPE)
    }

    fun visibleProjects(turnId: String): Set<String>? = cardsOf(turnId)?.visibleProjects

    private fun deny(turnId: String, target: AgentScopeTarget, targetId: String, reason: String): Nothing {
        log.info("에이전트 범위 거절: turnId={}, target={}, targetId={}, reason={}", turnId, target, targetId, reason)
        throw AgentScopeDeniedException()
    }

    private fun holdsNote(cards: AgentScope, noteId: String): Boolean = cards.projects.isNotEmpty() &&
        scopeQueryDao.findProjectIdsOfNotes(listOf(noteId)).any { it in cards.projects }
}

data class AgentScope(val notes: Set<String>, val projects: Set<String>, val visibleProjects: Set<String>)

data class ResolvedAgentScope(val workspaceId: String, val cards: AgentScope?, val withinWorkspace: Set<String>)
