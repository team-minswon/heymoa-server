package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.AnalysisJobResult
import com.heymoa.analysis.infra.ai.AnalysisProperties
import com.heymoa.analysis.infra.ai.HeymoaAiApi
import com.heymoa.analysis.infra.ai.dto.CreateAnalysisApiRequest
import com.heymoa.analysis.infra.ai.dto.SegmentPayload
import com.heymoa.transcription.application.TranscriptQueryDao
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

@Component
class AnalysisDispatchHandler(
    private val api: HeymoaAiApi,
    private val transcriptQueryDao: TranscriptQueryDao,
    private val statusHandler: AnalysisJobStatusHandler,
    private val properties: AnalysisProperties,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    // AI 접수(202) 성공 시 markRunning. 실패는 삼키고 상태를 유지한다(잡 손실 방지 — 워치독이 재시도/타임아웃).
    // 접수 후 응답 유실·markRunning 실패 같은 모호한 실패도 여기서 삼기므로, 재디스패치 실패를 즉시 FAILED로
    // 단정하지 않고(워치독이) 다음 타임아웃까지 잡을 살려둔다.
    fun dispatch(job: AnalysisJobResult) {
        runCatching {
            val request = CreateAnalysisApiRequest(
                analysisId = job.analysisId,
                noteId = job.noteId,
                callbackUrl = "${properties.ai.callbackBaseUrl}/internal/v1/callbacks/analyses/${job.analysisId}",
                segments = transcriptQueryDao.findAllByNoteId(job.noteId).map {
                    SegmentPayload(text = it.text, startMs = it.startedAtMs, endMs = it.endedAtMs)
                },
            )
            api.createAnalysis(request)
            statusHandler.markRunning(job.analysisId)
        }
            .onFailure { e ->
                log.warn(
                    "분석 디스패치 실패, 상태 유지 (워치독 재시도 대상): analysisId={}, noteId={}",
                    job.analysisId,
                    job.noteId,
                    e,
                )
            }
    }
}
