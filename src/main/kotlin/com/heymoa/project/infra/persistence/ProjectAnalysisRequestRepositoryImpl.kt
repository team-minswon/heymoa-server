package com.heymoa.project.infra.persistence

import com.heymoa.project.application.ProjectAnalysisRequestRepository
import com.heymoa.project.domain.ProjectAnalysisPurpose
import com.heymoa.project.domain.ProjectAnalysisRequest
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository
import java.time.Instant

interface ProjectAnalysisRequestJpaRepository : JpaRepository<ProjectAnalysisRequest, String> {
    fun findFirstByProjectIdAndPurposeOrderByCreatedAtDescIdDesc(
        projectId: String,
        purpose: ProjectAnalysisPurpose,
    ): ProjectAnalysisRequest?

    @Query("select r.projectId from ProjectAnalysisRequest r where r.id = :id")
    fun findProjectIdById(id: String): String?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from ProjectAnalysisRequest r where r.id = :id")
    fun findByIdForUpdate(id: String): ProjectAnalysisRequest?

    @Query(
        value = """
            select coalesce(cast(callback_body as jsonb) = cast(:body as jsonb), false)
            from project_analysis_requests where id = :id
        """,
        nativeQuery = true,
    )
    fun matchesCallback(id: String, body: String): Boolean?

    @Query(
        "select r.id from ProjectAnalysisRequest r where r.callbackBody is null and r.expiredAt is null " +
            "and r.createdAt < :deadline",
    )
    fun findExpiryCandidateIds(deadline: Instant): List<String>

    @Modifying(clearAutomatically = true)
    @Query(
        "update ProjectAnalysisRequest r set r.expiredAt = :now where r.id = :id and r.expiredAt is null " +
            "and r.callbackBody is null",
    )
    fun markExpired(id: String, now: Instant): Int
}

@Repository
class ProjectAnalysisRequestRepositoryImpl(private val jpa: ProjectAnalysisRequestJpaRepository) :
    ProjectAnalysisRequestRepository {
    override fun findProjectIdById(id: String): String? = jpa.findProjectIdById(id)
    override fun findById(id: String): ProjectAnalysisRequest? = jpa.findByIdOrNull(id)
    override fun findLatestByProjectIdAndPurpose(projectId: String, purpose: ProjectAnalysisPurpose) =
        jpa.findFirstByProjectIdAndPurposeOrderByCreatedAtDescIdDesc(projectId, purpose)

    override fun findByIdForUpdate(id: String): ProjectAnalysisRequest? = jpa.findByIdForUpdate(id)
    override fun matchesCallback(id: String, body: String): Boolean = jpa.matchesCallback(id, body) == true
    override fun save(request: ProjectAnalysisRequest): ProjectAnalysisRequest = jpa.save(request)
    override fun findExpiryCandidateIds(deadline: Instant): List<String> = jpa.findExpiryCandidateIds(deadline)
    override fun markExpired(id: String, now: Instant): Int = jpa.markExpired(id, now)
}
