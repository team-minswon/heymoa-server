package com.heymoa.project.infra.persistence

import com.heymoa.project.application.ProjectAnalysisRequestRepository
import com.heymoa.project.domain.ProjectAnalysisExecution
import com.heymoa.project.domain.ProjectAnalysisPurpose
import com.heymoa.project.domain.ProjectAnalysisRequest
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import io.hypersistence.tsid.TSID
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant

class ProjectAnalysisRequestRepositoryImplIT(
    private val requests: ProjectAnalysisRequestRepository,
    private val fixtures: Fixtures,
    private val transactionManager: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    @Test
    fun `저장하면 감사 시각이 채워진 모델을 돌려주고 넘긴 모델은 그대로다`() {
        val f = fixtures.memberWithNote()
        val draft = request(f.projectId, f.userId)

        val saved = requests.save(draft)

        assertThat(draft.createdAt).isEqualTo(Instant.EPOCH)
        assertThat(saved.createdAt).isAfter(Instant.EPOCH)
    }

    @Test
    fun `바꾼 요청은 저장해야 반영된다`() {
        val f = fixtures.memberWithNote()
        val saved = requests.save(request(f.projectId, f.userId))

        saved.bindExecution(execution(saved, "v"))
        assertThat(requests.findById(saved.id)?.runId).isNull()
        requests.save(saved)

        assertThat(requests.findById(saved.id)?.runId).isNotNull()
        assertThat(requests.findById(saved.id)?.inputVersion).isEqualTo("v")
    }

    @Test
    fun `저장은 만료 스윕이 적은 만료 시각을 덮지 않는다`() {
        val f = fixtures.memberWithNote()
        val stale = requests.save(request(f.projectId, f.userId))
        TransactionTemplate(transactionManager).execute { requests.markExpired(stale.id, Instant.now()) }

        stale.bindExecution(execution(stale, "v"))
        requests.save(stale)

        val read = requireNotNull(requests.findById(stale.id))
        assertThat(read.expiredAt).isNotNull()
        assertThat(read.inputVersion).isEqualTo("v")
    }

    private fun request(projectId: String, userId: String) = ProjectAnalysisRequest.create(
        TSID.Factory.getTsid().toString(),
        projectId,
        userId,
        ProjectAnalysisPurpose.CONCEPT_SUMMARY,
        0,
        0,
        "{}",
    )

    private fun execution(request: ProjectAnalysisRequest, inputVersion: String) = ProjectAnalysisExecution(
        request.id,
        TSID.Factory.getTsid().toString(),
        request.projectId,
        inputVersion,
        request.purpose,
    )
}
