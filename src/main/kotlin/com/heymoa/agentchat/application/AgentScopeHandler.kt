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
 * 노트 카드는 같은 프로젝트의 다른 노트를 허용하지 않는다. 여러 카드는 합집합이다.
 */
@Component
class AgentScopeHandler(
    private val messageRepository: AgentChatMessageRepository,
    private val scopeQueryDao: ScopeQueryDao,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * [turnId] 의 범위 밖이면 [AgentScopeDeniedException]. `WORKSPACE`·`NONE` 은 보지 않는다. 그 밖의 대상에 [targetId] 가
     * 없으면 경로 선언이 틀린 것이다.
     */
    fun require(turnId: String, target: AgentScopeTarget, targetId: String?) {
        if (target == AgentScopeTarget.WORKSPACE || target == AgentScopeTarget.NONE) return
        checkNotNull(targetId) { "범위 판정 대상 값이 없습니다: target=$target" }
        val cards = cardsOf(turnId) ?: return
        val allowed = when (target) {
            AgentScopeTarget.NOTE -> targetId in cards.notes || cards.holdsNote(targetId)
            AgentScopeTarget.PROJECT -> targetId in cards.projects
            AgentScopeTarget.TASK -> targetId in cards.taskProjects()
            AgentScopeTarget.WORKSPACE, AgentScopeTarget.NONE -> true
        }
        if (!allowed) {
            log.info("에이전트 범위 거절: turnId={}, reason={}, targetId={}", turnId, target, targetId)
            throw AgentScopeDeniedException()
        }
    }

    /**
     * 워크스페이스 단위 목록·검색이 결과를 좁힐 프로젝트. 카드가 없으면 `null`(좁히지 않는다). 할 일을 볼 수 있는 프로젝트라
     * 노트 카드 노트가 속한 프로젝트도 들어간다.
     */
    fun visibleProjects(turnId: String): Set<String>? = cardsOf(turnId)?.taskProjects()

    private fun cardsOf(turnId: String): Cards? {
        val scope = messageRepository.findUserMessageByTurnId(turnId)?.scope.orEmpty()
        if (scope.isEmpty()) return null
        return Cards(
            notes = scope.filter { it.kind == ScopeRefKind.NOTE }.map { it.id }.toSet(),
            projects = scope.filter { it.kind == ScopeRefKind.PROJECT }.map { it.id }.toSet(),
        )
    }

    private inner class Cards(val notes: Set<String>, val projects: Set<String>) {
        fun taskProjects(): Set<String> = projects + scopeQueryDao.findProjectIdsOfNotes(notes)

        /** 프로젝트 카드 프로젝트의 노트인가. 프로젝트 카드가 없으면 노트를 조회하지 않는다. */
        fun holdsNote(noteId: String): Boolean =
            projects.isNotEmpty() && scopeQueryDao.findProjectIdsOfNotes(listOf(noteId)).any { it in projects }
    }
}
