package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.ScopeOutOfWorkspaceException
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ScopeRefKind
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

/**
 * 스코프가 이 워크스페이스 것인지만 본다. **무엇을 볼지는 ai가 정한다.**
 *
 * 없는 id와 남의 워크스페이스 id를 **같은 오류로 접는다** — 갈라 답하면 존재가 샌다
 * (`product/definition`: "권한 밖 자료가 있었다는 사실도 드러내지 않는다").
 */
@Component
class ScopeAccessHandler(private val scopeQueryDao: ScopeQueryDao) {
    /**
     * 통과하면 제목까지 채운 [ScopeRef] 목록을 돌려준다 — 검사와 조회가 같은 쿼리라
     * 제목을 다시 당기지 않는다. 중복은 접는다.
     */
    @Transactional(readOnly = true)
    fun resolveWithin(workspaceId: String, noteIds: List<String>, projectIds: List<String>): List<ScopeRef> {
        val notes = noteIds.toSet()
        val projects = projectIds.toSet()
        if (notes.isEmpty() && projects.isEmpty()) return emptyList()

        val foundNotes = scopeQueryDao.findNotesWithin(workspaceId, notes)
        val foundProjects = scopeQueryDao.findProjectsWithin(workspaceId, projects)
        requireAllFound(notes, foundNotes.map { it.id }.toSet(), "회의록")
        requireAllFound(projects, foundProjects.map { it.id }.toSet(), "프로젝트")

        return foundNotes.map { ScopeRef(ScopeRefKind.NOTE, it.id, it.title) } +
            foundProjects.map { ScopeRef(ScopeRefKind.PROJECT, it.id, it.title) }
    }

    private fun requireAllFound(requested: Set<String>, found: Set<String>, label: String) {
        val missing = requested - found
        if (missing.isNotEmpty()) {
            // 어느 id가 빠졌는지는 **로그·메시지에 싣지 않는다.** 요청자가 이미 아는 값이고,
            // 존재 여부를 되돌려주면 남의 워크스페이스를 훑을 수 있다.
            throw ScopeOutOfWorkspaceException("이 워크스페이스에 없는 ${label}이 포함됐습니다.")
        }
    }
}
