package com.heymoa.project.application

import com.heymoa.project.domain.ProjectTerm

interface ProjectTermRepository {
    /** 더한 순서(id 순)로 돌려준다. */
    fun findAllByProjectId(projectId: String): List<ProjectTerm>

    /** [key] 는 [ProjectTerm.key] 다. */
    fun findByProjectIdAndKey(projectId: String, key: String): ProjectTerm?

    fun countByProjectId(projectId: String): Int

    fun save(term: ProjectTerm): ProjectTerm

    /** 이미 없어도 아무 일도 없다. 다른 프로젝트의 용어는 지우지 않는다. */
    fun deleteByIdAndProjectId(id: String, projectId: String)
}
