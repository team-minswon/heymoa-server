package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.application.AnalysisJobQueryDao
import com.heymoa.analysis.domain.AnalysisJob
import com.heymoa.analysis.domain.AnalysisJobStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class AnalysisJobQueryDaoIT(
    private val queryDao: AnalysisJobQueryDao,
    private val analysisJobJpaRepository: AnalysisJobJpaRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `가장 최근 잡 결과를 반환한다`() {
        val noteId = requireNotNull(fixtures.noteOnly().id)
        analysisJobJpaRepository.saveAndFlush(AnalysisJob.create(noteId))
        val newer = analysisJobJpaRepository.saveAndFlush(AnalysisJob.create(noteId))

        val latest = queryDao.findLatestResultByNoteId(noteId)

        assertThat(latest?.analysisId).isEqualTo(newer.id)
        assertThat(latest?.status).isEqualTo(AnalysisJobStatus.PENDING)
    }

    @Test
    fun `잡이 없으면 null을 반환한다`() {
        val noteId = requireNotNull(fixtures.noteOnly().id)

        assertThat(queryDao.findLatestResultByNoteId(noteId)).isNull()
    }
}
