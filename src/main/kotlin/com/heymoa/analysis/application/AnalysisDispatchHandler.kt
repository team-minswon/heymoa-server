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

    /** 성공(202 + markRunning) 시 true, 실패 시 false(잡 상태 유지). 워치독이 재실패를 판단하는 데 쓴다. */
    fun dispatch(job: AnalysisJobResult): Boolean = runCatching {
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
        .isSuccess
}
