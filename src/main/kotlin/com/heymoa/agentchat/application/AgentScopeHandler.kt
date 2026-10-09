package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.AgentScopeDeniedException
import com.heymoa.agentchat.domain.AgentScopeTarget
import com.heymoa.agentchat.domain.ScopeRefKind
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

/**
 * 턴에 붙인 카드(USER 행의 `scope`)를 에이전트 내부 경로의 권한 경계로 쓴다. 범위는 그 턴의 값으로 고정한다 — 쓰기는
 * 승인한 턴, 읽기는 `turnId` 의 턴이다. 카드가 없으면 워크스페이스 전체를 허용한다(멤버 여부는 가드가 이미 봤다).
 *
 * 프로젝트 카드는 그 프로젝트와 그 노트·할 일을, 노트 카드는 그 노트와 그 노트가 속한 프로젝트의 할 일을 허용한다.
 * 노트 카드 프로젝트는 읽기로는 보이지만(목록·상세) 할 일 밖의 쓰기(회의 생성)는 허용하지 않는다.
 * 노트 카드는 같은 프로젝트의 다른 노트를 허용하지 않는다. 여러 카드는 합집합이다.
 */
@Component
class AgentScopeHandler(
    private val messageRepository: AgentChatMessageRepository,
    private val scopeQueryDao: ScopeQueryDao,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * [turnId] 의 카드를 한 번 푼다. 카드가 없으면 `null`(모두 허용). 일괄 쓰기는 이 값을 한 번 풀어 항목마다 [require] 에
     * 넘긴다 — 할 일 판정은 그 뒤로 조회가 없다.
     */
    fun cardsOf(turnId: String): AgentScope? {
        val scope = messageRepository.findUserMessageByTurnId(turnId)?.scope.orEmpty()
        if (scope.isEmpty()) return null
        val notes = scope.filter { it.kind == ScopeRefKind.NOTE }.map { it.id }.toSet()
        val projects = scope.filter { it.kind == ScopeRefKind.PROJECT }.map { it.id }.toSet()
        return AgentScope(notes, projects, projects + scopeQueryDao.findProjectIdsOfNotes(notes))
    }

    /** [turnId] 의 범위 밖이면 [AgentScopeDeniedException]. `WORKSPACE`·`NONE` 은 카드를 읽지도 않는다. */
    fun require(turnId: String, target: AgentScopeTarget, targetId: String?, write: Boolean) {
        if (target == AgentScopeTarget.WORKSPACE || target == AgentScopeTarget.NONE) return
        require(turnId, cardsOf(turnId), target, targetId, write)
    }

    /**
     * 이미 푼 [cards] 로 판정한다. [write] 는 프로젝트 대상에서만 갈린다 — 노트 카드 프로젝트는 읽기만 된다.
     * `NOTE`·`PROJECT`·`TASK` 에 [targetId] 가 없으면 경로 선언이 틀린 것이다.
     */
    fun require(turnId: String, cards: AgentScope?, target: AgentScopeTarget, targetId: String?, write: Boolean) {
        if (target == AgentScopeTarget.WORKSPACE || target == AgentScopeTarget.NONE) return
        checkNotNull(targetId) { "범위 판정 대상 값이 없습니다: target=$target" }
        if (cards == null) return
        val allowed = when (target) {
            AgentScopeTarget.NOTE -> targetId in cards.notes || holdsNote(cards, targetId)
            AgentScopeTarget.PROJECT -> targetId in (if (write) cards.projects else cards.visibleProjects)
            AgentScopeTarget.TASK -> targetId in cards.visibleProjects
            AgentScopeTarget.WORKSPACE, AgentScopeTarget.NONE -> true
        }
        if (!allowed) {
            log.info("에이전트 범위 거절: turnId={}, target={}, targetId={}, reason=out_of_scope", turnId, target, targetId)
            throw AgentScopeDeniedException()
        }
    }

    /** 워크스페이스 단위 목록·검색이 결과를 좁힐 프로젝트. 카드가 없으면 `null`(좁히지 않는다). */
    fun visibleProjects(turnId: String): Set<String>? = cardsOf(turnId)?.visibleProjects

    /** 프로젝트 카드 프로젝트의 노트인가. 프로젝트 카드가 없으면 노트를 조회하지 않는다. */
    private fun holdsNote(cards: AgentScope, noteId: String): Boolean = cards.projects.isNotEmpty() &&
        scopeQueryDao.findProjectIdsOfNotes(listOf(noteId)).any { it in cards.projects }
}

/**
 * 한 턴의 카드를 푼 값. [visibleProjects] 는 할 일과 프로젝트 읽기가 허용되는 프로젝트다 — 프로젝트 카드와 노트 카드 노트가
 * 속한 프로젝트.
 */
data class AgentScope(val notes: Set<String>, val projects: Set<String>, val visibleProjects: Set<String>)
