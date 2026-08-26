package com.heymoa.analysis.application

import com.heymoa.analysis.application.exception.AnalysisJobNotFoundException
import com.heymoa.analysis.domain.AnalysisJob
import com.heymoa.analysis.domain.MeetingItem
import com.heymoa.analysis.domain.MeetingItemEvidence
import com.heymoa.analysis.domain.MeetingItemSourceCandidate
import com.heymoa.analysis.presentation.api.dto.AnalysisCallbackRequest
import com.heymoa.analysis.presentation.api.dto.AnalysisFailedCallback
import com.heymoa.analysis.presentation.api.dto.AnalysisSucceededCallback
import com.heymoa.analysis.presentation.api.dto.CandidateRevisionReferencePayload
import com.heymoa.transcription.application.TranscriptQueryDao
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class PersistAnalysisResultService(
    private val analysisJobRepository: AnalysisJobRepository,
    private val meetingItemRepository: MeetingItemRepository,
    private val transcriptQueryDao: TranscriptQueryDao,
    private val candidateLedgerRepository: AnalysisCandidateLedgerSnapshotRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(analysisId: String, request: AnalysisCallbackRequest) {
        val job = analysisJobRepository.findByIdForUpdate(analysisId) ?: throw AnalysisJobNotFoundException()
        when (request) {
            is AnalysisSucceededCallback -> persistSucceeded(analysisId, job, request)

            is AnalysisFailedCallback -> {
                job.markFailed(request.error.code, request.error.message)
                // 성공과 같은 INFO다. AI가 코드로 알려 준 확정 FAILED는 되돌릴 것이 없는 도메인
                // 상태 전이이고, rule logging의 WARN 칸은 "되돌릴 수 있는 이상"이다. 레벨이
                // 같아야 outcome= 라벨로 성공/실패 비율을 뽑을 수 있다.
                log.info(
                    "분석 결과 저장: analysisId={}, noteId={}, outcome=FAILED, errorCode={}",
                    analysisId,
                    job.noteId,
                    request.error.code,
                )
            }
        }
    }

    /**
     * **중복 SUCCEEDED 콜백은 설계된 경로다** — 워치독 재디스패치에 heymoa-ai가 보관분을 그대로
     * 재발신한다. 가드가 없으면 두 번째 콜백의 항목 INSERT가 `UNIQUE (analysis_id, kind, position)`에
     * 부딪혀 500이 나고, ai는 그것을 실패로 보고 삼키므로 잡은 SUCCEEDED인데 항목은 반쪽만 남는다.
     *
     * `findByIdForUpdate`가 잡은 **같은 트랜잭션 안에서** 확인해야 두 콜백이 겹쳐 들어와도 한쪽이
     * 락을 기다렸다가 이미 종료된 것을 본다.
     */
    private fun persistSucceeded(analysisId: String, job: AnalysisJob, request: AnalysisSucceededCallback) {
        if (job.isTerminal()) {
            log.info(
                "이미 종료된 잡의 중복 callback을 무시한다: analysisId={}, noteId={}, status={}",
                analysisId,
                job.noteId,
                job.status,
            )
            return
        }

        // FK는 세그먼트의 존재만 보고 *이 노트의* 것인지는 안 본다. 그래서 소속을 여기서 대조한다.
        val ownedSegmentIds = transcriptQueryDao.findSegmentIdsByNoteId(job.noteId).toSet()
        var duplicated = 0
        var foreign = 0
        var overflowed = 0

        // **본문이 빈 항목은 거절이 아니라 버린다.** 도메인이 blank를 막는데 그대로 넘기면
        // 500이 나고, 트랜잭션이 통째로 롤백되어 분석 하나가 항목 하나 때문에 유실된다.
        var blank = 0
        val ledger = candidateLedgerRepository.findByAnalysisId(analysisId)
        val ledgerOrder = ledger?.candidates.orEmpty().mapIndexed { index, candidate ->
            CandidatePair(candidate.candidateId, candidate.revision) to index
        }.toMap()
        val ledgerCandidateIds = ledger?.candidates.orEmpty().mapTo(hashSetOf()) { it.candidateId }
        var unknownCandidates = 0
        var revisionMismatches = 0

        // 같은 kind가 두 번 온 콜백에서도 position이 겹치지 않게 kind로 모아 한 번만 번호를 매긴다.
        val itemsWithEvidence = request.sections.groupBy({ it.kind }, { it.items })
            .flatMap { (kind, itemLists) ->
                val payloads = itemLists.flatten()
                val usable = payloads.filter { it.content.isNotBlank() }
                blank += payloads.size - usable.size
                usable.mapIndexed { position, payload ->
                    // **사유를 갈라 센다.** 하나로 묶으면 근거가 왜 안 붙었는지 로그만 보고
                    // 알 수 없다 — 남의 노트를 가리킨 것과 개수를 넘긴 것은 고칠 곳이 다르다.
                    val distinct = payload.evidence.distinct()
                    val owned = distinct.filter { it in ownedSegmentIds }
                    val kept = owned.take(MeetingItemEvidence.MAX_POSITION + 1)
                    duplicated += payload.evidence.size - distinct.size
                    foreign += distinct.size - owned.size
                    overflowed += owned.size - kept.size
                    val sources = payload.sourceCandidates
                        .distinctBy { CandidatePair(it.candidateId, it.revision) }
                        .mapNotNull { source ->
                            val pair = CandidatePair(source.candidateId, source.revision)
                            val order = ledgerOrder[pair]
                            if (order == null) {
                                if (source.candidateId in
                                    ledgerCandidateIds
                                ) {
                                    revisionMismatches++
                                } else {
                                    unknownCandidates++
                                }
                                null
                            } else {
                                OrderedSource(source, order)
                            }
                        }
                        .sortedBy(OrderedSource::order)
                        .map(OrderedSource::source)
                    ItemToPersist(
                        MeetingItem.create(analysisId, job.noteId, kind, position, payload.content),
                        kept,
                        sources,
                    )
                }
            }

        val savedItems = meetingItemRepository.saveItems(itemsWithEvidence.map { it.item })
        meetingItemRepository.saveEvidence(
            savedItems.zip(itemsWithEvidence).flatMap { (item, toPersist) ->
                toPersist.evidence.mapIndexed { position, segmentId ->
                    MeetingItemEvidence.create(requireNotNull(item.id), segmentId, position)
                }
            },
        )
        meetingItemRepository.saveSourceCandidates(
            savedItems.zip(itemsWithEvidence).flatMap { (item, toPersist) ->
                toPersist.sources.mapIndexed { position, source ->
                    MeetingItemSourceCandidate.create(
                        requireNotNull(item.id),
                        source.candidateId,
                        source.revision,
                        position,
                    )
                }
            },
        )
        job.markSucceeded()

        log.info(
            "분석 결과 저장: analysisId={}, noteId={}, outcome=SUCCEEDED, items={}, " +
                "blankItems={}, duplicatedEvidence={}, foreignEvidence={}, overflowedEvidence={}, " +
                "unknownSourceCandidates={}, revisionMismatchSourceCandidates={}",
            analysisId,
            job.noteId,
            savedItems.size,
            blank,
            duplicated,
            foreign,
            overflowed,
            unknownCandidates,
            revisionMismatches,
        )
    }

    private data class CandidatePair(val candidateId: String, val revision: Long)

    private data class OrderedSource(val source: CandidateRevisionReferencePayload, val order: Int)

    private data class ItemToPersist(
        val item: MeetingItem,
        val evidence: List<String>,
        val sources: List<CandidateRevisionReferencePayload>,
    )
}
