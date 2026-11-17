package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.ScopeOutOfWorkspaceException
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ScopeRefKind
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

@Component
class ScopeAccessHandler(private val scopeQueryDao: ScopeQueryDao) {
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
            throw ScopeOutOfWorkspaceException("이 워크스페이스에 없는 ${label}이 포함됐습니다.")
        }
    }
}
