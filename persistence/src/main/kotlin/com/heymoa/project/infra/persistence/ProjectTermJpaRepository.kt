package com.heymoa.project.infra.persistence

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query

interface ProjectTermJpaRepository : JpaRepository<ProjectTermEntity, String> {
    fun findAllByProjectIdOrderByIdAsc(projectId: String): List<ProjectTermEntity>

    fun findByProjectIdAndNormalizedTerm(projectId: String, normalizedTerm: String): ProjectTermEntity?

    fun countByProjectId(projectId: String): Int

    /** 파생 삭제는 읽고 지워서, 같은 행을 동시에 지우면 뒤 요청이 낙관적 잠금 실패(409)가 된다. 한 문장으로 지워 0행도 성공이다. */
    @Modifying
    @Query("delete from ProjectTermEntity t where t.id = :id and t.projectId = :projectId")
    fun deleteByIdAndProjectId(id: String, projectId: String)
}
