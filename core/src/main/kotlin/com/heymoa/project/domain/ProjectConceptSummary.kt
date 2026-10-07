package com.heymoa.project.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table

enum class ProjectConceptSummaryStatus { NOT_REQUESTED, GENERATING, SUCCEEDED, UNAVAILABLE, FAILED }

@Entity
@Table(name = "project_concept_summaries")
class ProjectConceptSummary private constructor(@Id @Column(length = 13, updatable = false) val projectId: String) :
    AuditableEntity() {
    @Enumerated(EnumType.STRING)
    @Column(length = 24, nullable = false)
    var status: ProjectConceptSummaryStatus = ProjectConceptSummaryStatus.NOT_REQUESTED
        protected set

    @Column(length = 13)
    var generationRequestId: String? = null
        protected set

    @Column(columnDefinition = "TEXT")
    var generationErrorCode: String? = null
        protected set

    @Column(columnDefinition = "TEXT")
    var generationUnavailableReason: String? = null
        protected set

    @Column(length = 13)
    var successRequestId: String? = null
        protected set

    @Column(columnDefinition = "TEXT")
    var successResultVersion: String? = null
        protected set

    @Column(columnDefinition = "TEXT")
    var successCriteria: String? = null
        protected set

    /** 성공한 요약이 어느 판의 것인가. 더 새로운 성공만 덮게 하려고 요약 행이 직접 든다 (APP-676). */
    @Column
    var successDescriptionRevision: Long? = null
        protected set

    @Column
    var successApprovalVersion: Long? = null
        protected set

    fun begin(requestId: String) {
        if (generationRequestId == requestId) return
        generationRequestId = requestId
        generationErrorCode = null
        generationUnavailableReason = null
        status = ProjectConceptSummaryStatus.GENERATING
    }

    /**
     * 뒤 요청이 이미 자리를 가져갔어도 **결과는 버리지 않는다.** 낡은 요약이 아무것도 없는 것보다
     * 낫고, 읽기 경로의 `stale` 이 낡았다는 사실을 말한다. 버리던 시절에는 판 9 가 성공해도
     * 사용자가 빈 FAILED 를 봤다 (APP-676).
     *
     * `status` 는 최신 요청만 정한다. 앞 요청이 status 를 되돌리면 진행 중인 생성이 끝난 것처럼 보인다.
     */
    fun succeed(
        requestId: String,
        descriptionRevision: Long,
        approvalVersion: Long,
        resultVersion: String,
        criteria: String,
    ) {
        if (generationRequestId != requestId) {
            // 같은 판이면 갈아치울 이유가 없고, 더 낡은 판은 새 결과를 덮으면 안 된다.
            if (!isNewerThanStoredSuccess(descriptionRevision, approvalVersion)) return
            require(criteria.isNotBlank())
            storeSuccess(requestId, descriptionRevision, approvalVersion, resultVersion, criteria)
            return
        }
        if (status != ProjectConceptSummaryStatus.GENERATING) {
            if (status == ProjectConceptSummaryStatus.SUCCEEDED && successRequestId == requestId &&
                successResultVersion == resultVersion
            ) {
                return
            }
            throw ProjectKnowledgeConflictException()
        }
        require(criteria.isNotBlank())
        storeSuccess(requestId, descriptionRevision, approvalVersion, resultVersion, criteria)
        status = ProjectConceptSummaryStatus.SUCCEEDED
    }

    private fun isNewerThanStoredSuccess(descriptionRevision: Long, approvalVersion: Long): Boolean {
        val storedDescription = successDescriptionRevision ?: return true
        val storedApproval = successApprovalVersion ?: return true
        return descriptionRevision > storedDescription || approvalVersion > storedApproval
    }

    private fun storeSuccess(
        requestId: String,
        descriptionRevision: Long,
        approvalVersion: Long,
        resultVersion: String,
        criteria: String,
    ) {
        successRequestId = requestId
        successResultVersion = resultVersion
        successCriteria = criteria
        successDescriptionRevision = descriptionRevision
        successApprovalVersion = approvalVersion
    }

    fun fail(requestId: String, errorCode: String) = finishWithoutResult(requestId, errorCode, null)

    fun unavailable(requestId: String, reason: String) = finishWithoutResult(requestId, null, reason)

    fun finish(request: ProjectAnalysisRequest, completion: ProjectSummaryCompletion) {
        when (completion) {
            is ProjectSummaryCompletion.Failed -> fail(request.id, completion.code)

            is ProjectSummaryCompletion.Succeeded -> {
                val reason = completion.content.unavailableReason
                if (reason != null) {
                    unavailable(request.id, reason)
                } else {
                    require(completion.content.statements.isNotEmpty())
                    succeed(
                        request.id,
                        request.descriptionRevision,
                        request.approvalVersion,
                        completion.resultVersion,
                        completion.content.criteria,
                    )
                }
            }
        }
    }

    private fun finishWithoutResult(requestId: String, errorCode: String?, reason: String?) {
        if (generationRequestId != requestId) return
        require((errorCode?.isNotBlank() == true) xor (reason?.isNotBlank() == true))
        val next = when (errorCode) {
            null -> ProjectConceptSummaryStatus.UNAVAILABLE
            else -> ProjectConceptSummaryStatus.FAILED
        }
        if (status != ProjectConceptSummaryStatus.GENERATING) {
            if (status == next && generationErrorCode == errorCode && generationUnavailableReason == reason) return
            throw ProjectKnowledgeConflictException()
        }
        generationErrorCode = errorCode
        generationUnavailableReason = reason
        status = next
    }

    companion object {
        fun create(projectId: String) = ProjectConceptSummary(projectId)
    }
}
