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

interface ProjectAnalysisRequestJpaRepository : JpaRepository<ProjectAnalysisRequestEntity, String> {
    fun findFirstByProjectIdAndPurposeOrderByCreatedAtDescIdDesc(
        projectId: String,
        purpose: ProjectAnalysisPurpose,
    ): ProjectAnalysisRequestEntity?

    @Query("select r.projectId from ProjectAnalysisRequestEntity r where r.id = :id")
    fun findProjectIdById(id: String): String?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from ProjectAnalysisRequestEntity r where r.id = :id")
    fun findByIdForUpdate(id: String): ProjectAnalysisRequestEntity?

    @Query(
        value = """
            select coalesce(cast(callback_body as jsonb) = cast(:body as jsonb), false)
            from project_analysis_requests where id = :id
        """,
        nativeQuery = true,
    )
    fun matchesCallback(id: String, body: String): Boolean?

    @Query(
        "select r.id from ProjectAnalysisRequestEntity r where r.callbackBody is null and r.expiredAt is null " +
            "and r.createdAt < :deadline",
    )
    fun findExpiryCandidateIds(deadline: Instant): List<String>

    @Modifying(clearAutomatically = true)
    @Query(
        "update ProjectAnalysisRequestEntity r set r.expiredAt = :now where r.id = :id and r.expiredAt is null " +
            "and r.callbackBody is null",
    )
    fun markExpired(id: String, now: Instant): Int
}

@Repository
class ProjectAnalysisRequestRepositoryImpl(private val jpa: ProjectAnalysisRequestJpaRepository) :
    ProjectAnalysisRequestRepository {
    override fun findProjectIdById(id: String): String? = jpa.findProjectIdById(id)
    override fun findById(id: String): ProjectAnalysisRequest? = jpa.findByIdOrNull(id)?.toDomain()
    override fun findLatestByProjectIdAndPurpose(projectId: String, purpose: ProjectAnalysisPurpose) =
        jpa.findFirstByProjectIdAndPurposeOrderByCreatedAtDescIdDesc(projectId, purpose)?.toDomain()

    override fun findByIdForUpdate(id: String): ProjectAnalysisRequest? = jpa.findByIdForUpdate(id)?.toDomain()
    override fun matchesCallback(id: String, body: String): Boolean = jpa.matchesCallback(id, body) == true

    /** id 는 부르는 쪽이 정한다. 저장된 행이 있으면 읽어 바뀐 값을 반영하고(만료 시각은 안 덮는다) 없으면 새 행이다. */
    override fun save(request: ProjectAnalysisRequest): ProjectAnalysisRequest {
        val entity = jpa.findByIdOrNull(request.id)?.also { it.reflect(request) }
            ?: ProjectAnalysisRequestEntity.from(request)
        return jpa.save(entity).toDomain()
    }

    override fun findExpiryCandidateIds(deadline: Instant): List<String> = jpa.findExpiryCandidateIds(deadline)
    override fun markExpired(id: String, now: Instant): Int = jpa.markExpired(id, now)
}
