package com.heymoa.analysis.application

import com.heymoa.analysis.application.exception.AnalysisJobNotFoundException
import com.heymoa.analysis.domain.AnalysisJob
import com.heymoa.analysis.domain.AnalysisJobStatus
import com.heymoa.analysis.infra.persistence.AnalysisJobJpaRepository
import com.heymoa.analysis.presentation.api.dto.AnalysisErrorPayload
import com.heymoa.analysis.presentation.api.dto.AnalysisFailedCallback
import com.heymoa.analysis.presentation.api.dto.AnalysisSucceededCallback
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class PersistAnalysisResultServiceIT(
    private val service: PersistAnalysisResultService,
    private val analysisJobJpaRepository: AnalysisJobJpaRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `SUCCEEDED callback을 저장하고 상태를 전이한다`() {
        val job = savePendingJob()

        service(requireNotNull(job.id), AnalysisSucceededCallback("개요", "- 액션", "- 인사이트"))

        val saved = analysisJobJpaRepository.findById(requireNotNull(job.id)).orElseThrow()
        assertThat(saved.status).isEqualTo(AnalysisJobStatus.SUCCEEDED)
        assertThat(saved.overview).isEqualTo("개요")
        assertThat(saved.actionItems).isEqualTo("- 액션")
        assertThat(saved.insights).isEqualTo("- 인사이트")
    }

    @Test
    fun `FAILED callback을 저장하고 상태를 전이한다`() {
        val job = savePendingJob()

        service(requireNotNull(job.id), AnalysisFailedCallback(AnalysisErrorPayload("TIMEOUT", "시간 초과")))

        val saved = analysisJobJpaRepository.findById(requireNotNull(job.id)).orElseThrow()
        assertThat(saved.status).isEqualTo(AnalysisJobStatus.FAILED)
        assertThat(saved.errorCode).isEqualTo("TIMEOUT")
        assertThat(saved.errorMessage).isEqualTo("시간 초과")
    }

    @Test
    fun `이미 종료된 잡의 중복 callback은 무시한다`() {
        val job = savePendingJob()
        service(requireNotNull(job.id), AnalysisSucceededCallback("첫 결과", "a", "b"))

        service(requireNotNull(job.id), AnalysisSucceededCallback("두번째", "c", "d"))

        val saved = analysisJobJpaRepository.findById(requireNotNull(job.id)).orElseThrow()
        assertThat(saved.overview).isEqualTo("첫 결과")
    }

    @Test
    fun `존재하지 않는 잡이면 예외를 던진다`() {
        assertThatThrownBy {
            service("0000000000000", AnalysisSucceededCallback("x", "y", "z"))
        }.isInstanceOf(AnalysisJobNotFoundException::class.java)
    }

    private fun savePendingJob(): AnalysisJob =
        analysisJobJpaRepository.saveAndFlush(AnalysisJob.create(requireNotNull(fixtures.noteOnly().id)))
}
