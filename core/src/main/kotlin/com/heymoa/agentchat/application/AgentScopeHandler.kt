package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.AgentScopeDeniedException
import com.heymoa.agentchat.domain.AgentScopeTarget
import com.heymoa.agentchat.domain.ScopeRefKind
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

/** 범위 거절 로그의 `reason` 값입니다. */
private const val REASON_OTHER_WORKSPACE = "other_workspace"
private const val REASON_OUT_OF_SCOPE = "out_of_scope"

/**
 * 에이전트 내부 경로의 권한 경계 둘을 봅니다.
 *
 * 1. **대화 워크스페이스.** 대상(노트·프로젝트·할 일의 프로젝트·경로의 워크스페이스)이 대화의 워크스페이스 안이어야 합니다.
 *    카드가 없는 턴도 늘 봅니다 — 두 워크스페이스의 멤버가 A 의 대화로 B 의 자원에 닿지 못하게 합니다. 없는 대상도 같은
 *    거절입니다 — 갈라 답하면 다른 워크스페이스에 그 대상이 있다는 사실이 샙니다.
 * 2. **카드 범위.** 턴에 붙인 카드(USER 행의 `scope`)입니다. 범위는 그 턴의 값으로 고정합니다 — 쓰기는 승인한 턴, 읽기는
 *    `turnId` 의 턴입니다. 카드가 없으면 워크스페이스 전체를 허용합니다(멤버 여부는 가드가 이미 봤습니다).
 *
 * 프로젝트 카드는 그 프로젝트와 그 노트·할 일을, 노트 카드는 그 노트와 그 노트가 속한 프로젝트의 할 일을 허용합니다.
 * 노트 카드 프로젝트는 읽기로는 보이지만(목록·상세) 할 일 밖의 쓰기(회의 생성)는 허용하지 않습니다.
 * 노트 카드는 같은 프로젝트의 다른 노트를 허용하지 않습니다. 여러 카드는 합집합입니다.
 */
@Component
class AgentScopeHandler(
    private val messageRepository: AgentChatMessageRepository,
    private val scopeQueryDao: ScopeQueryDao,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** [turnId] 의 카드를 한 번 풉니다. 카드가 없으면 `null`(모두 허용)입니다. */
    fun cardsOf(turnId: String): AgentScope? {
        val scope = messageRepository.findUserMessageByTurnId(turnId)?.scope.orEmpty()
        if (scope.isEmpty()) return null
        val notes = scope.filter { it.kind == ScopeRefKind.NOTE }.map { it.id }.toSet()
        val projects = scope.filter { it.kind == ScopeRefKind.PROJECT }.map { it.id }.toSet()
        return AgentScope(notes, projects, projects + scopeQueryDao.findProjectIdsOfNotes(notes))
    }

    /**
     * [targetIds] 의 판정에 쓸 값(카드와 대화 워크스페이스 [workspaceId] 안에 있는 대상)을 한 번에 풉니다. 일괄 쓰기는 항목 값을
     * 모아 한 번 풀고 항목마다 [require] 에 넘깁니다 — 그 뒤로 항목마다 조회가 없습니다. `WORKSPACE`·`NONE` 은 아무것도 읽지
     * 않습니다.
     */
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

    /** [turnId]·[workspaceId] 의 대화에서 대상이 경계 밖이면 [AgentScopeDeniedException] 을 던집니다. */
    fun require(turnId: String, workspaceId: String, target: AgentScopeTarget, targetId: String?, write: Boolean) =
        require(turnId, resolve(turnId, workspaceId, target, listOfNotNull(targetId)), target, targetId, write)

    /**
     * 이미 푼 [resolved] 로 판정합니다. [write] 는 프로젝트 대상에서만 갈립니다 — 노트 카드 프로젝트는 읽기만 됩니다.
     * `NONE` 밖의 대상에 [targetId] 가 없으면 경로 선언이 틀린 것입니다.
     */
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

    /** 워크스페이스 단위 목록·검색이 결과를 좁힐 프로젝트입니다. 카드가 없으면 `null`(좁히지 않습니다)입니다. */
    fun visibleProjects(turnId: String): Set<String>? = cardsOf(turnId)?.visibleProjects

    private fun deny(turnId: String, target: AgentScopeTarget, targetId: String, reason: String): Nothing {
        log.info("에이전트 범위 거절: turnId={}, target={}, targetId={}, reason={}", turnId, target, targetId, reason)
        throw AgentScopeDeniedException()
    }

    /** 프로젝트 카드 프로젝트의 노트인가입니다. 프로젝트 카드가 없으면 노트를 조회하지 않습니다. */
    private fun holdsNote(cards: AgentScope, noteId: String): Boolean = cards.projects.isNotEmpty() &&
        scopeQueryDao.findProjectIdsOfNotes(listOf(noteId)).any { it in cards.projects }
}

/**
 * 한 턴의 카드를 푼 값입니다. [visibleProjects] 는 할 일과 프로젝트 읽기가 허용되는 프로젝트입니다 — 프로젝트 카드와 노트 카드
 * 노트가 속한 프로젝트입니다.
 */
data class AgentScope(val notes: Set<String>, val projects: Set<String>, val visibleProjects: Set<String>)

/**
 * 한 번 푼 판정 값입니다. [workspaceId] 는 대화의 워크스페이스, [cards] 는 카드가 없으면 `null`, [withinWorkspace] 는 대상 중
 * 그 워크스페이스에 실재하는 것입니다(없는 대상과 다른 워크스페이스의 대상은 빠집니다).
 */
data class ResolvedAgentScope(val workspaceId: String, val cards: AgentScope?, val withinWorkspace: Set<String>)
