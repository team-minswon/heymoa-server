package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.application.MeetingAnalysisRequestRepository
import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.analysis.domain.MeetingAnalysisSchema
import com.heymoa.shared.domain.MeetingAnalysisRegion
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import io.hypersistence.tsid.TSID
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant

class MeetingAnalysisRequestRepositoryImplIT(
    private val requests: MeetingAnalysisRequestRepository,
    private val fixtures: Fixtures,
    private val transactionManager: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    @Test
    fun `영역을 요청한 최신 요청은 그 영역을 요청하지 않은 더 새 요청을 건너뛴다`() {
        val f = fixtures.memberWithNote()
        val older = requests.save(request(f.noteId, f.userId, MeetingAnalysisSchema.LEGACY_REGIONS))
        val newer = requests.save(request(f.noteId, f.userId, listOf(MeetingAnalysisRegion.EVALUATION)))

        assertThat(requests.findLatestByNoteId(f.noteId)?.id).isEqualTo(newer.id)
        assertThat(requests.findLatestByNoteIdRequesting(f.noteId, MeetingAnalysisRegion.SUMMARY)?.id)
            .isEqualTo(older.id)
        assertThat(requests.findLatestByNoteIdRequesting(f.noteId, MeetingAnalysisRegion.EVALUATION)?.id)
            .isEqualTo(newer.id)
    }

    @Test
    fun `그 영역을 요청한 적이 없으면 없다`() {
        val f = fixtures.memberWithNote()
        requests.save(request(f.noteId, f.userId, listOf(MeetingAnalysisRegion.RELATIONS)))

        assertThat(requests.findLatestByNoteIdRequesting(f.noteId, MeetingAnalysisRegion.SUMMARY)).isNull()
    }

    @Test
    fun `저장하면 감사 시각이 채워진 모델을 돌려주고 넘긴 모델은 그대로다`() {
        val f = fixtures.memberWithNote()
        val draft = request(f.noteId, f.userId, MeetingAnalysisSchema.LEGACY_REGIONS)

        val saved = requests.save(draft)

        assertThat(draft.createdAt).isEqualTo(Instant.EPOCH)
        assertThat(saved.createdAt).isAfter(Instant.EPOCH)
        assertThat(saved.requestedRegions).isEqualTo(MeetingAnalysisSchema.LEGACY_REGIONS)
    }

    @Test
    fun `바꾼 요청은 저장해야 반영된다`() {
        val f = fixtures.memberWithNote()
        val saved = requests.save(request(f.noteId, f.userId, MeetingAnalysisSchema.LEGACY_REGIONS))

        saved.bindExecution("0HZX2K7M9Q4AX", "v")
        assertThat(requests.findById(saved.id)?.runId).isNull()
        requests.save(saved)

        assertThat(requests.findById(saved.id)?.runId).isEqualTo("0HZX2K7M9Q4AX")
        assertThat(requests.findById(saved.id)?.inputVersion).isEqualTo("v")
    }

    @Test
    fun `저장은 만료 스윕이 적은 만료 시각을 덮지 않는다`() {
        val f = fixtures.memberWithNote()
        val stale = requests.save(request(f.noteId, f.userId, MeetingAnalysisSchema.LEGACY_REGIONS))
        TransactionTemplate(transactionManager).execute { requests.markExpired(stale.id, Instant.now()) }

        stale.bindExecution("0HZX2K7M9Q4AX", "v")
        requests.save(stale)

        val read = requireNotNull(requests.findById(stale.id))
        assertThat(read.expiredAt).isNotNull()
        assertThat(read.runId).isEqualTo("0HZX2K7M9Q4AX")
    }

    private fun request(noteId: String, userId: String, regions: List<MeetingAnalysisRegion>) =
        MeetingAnalysisRequest.create(TSID.Factory.getTsid().toString(), noteId, userId, "{}", regions)
}
