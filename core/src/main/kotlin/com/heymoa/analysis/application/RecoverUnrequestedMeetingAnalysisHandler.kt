package com.heymoa.analysis.application

import com.heymoa.note.application.NoteWriteHandler
import com.heymoa.shared.application.LogContext
import com.heymoa.shared.application.withLogContext
import com.heymoa.shared.infra.AnalysisProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

@Component
class RecoverUnrequestedMeetingAnalysisHandler(
    private val watch: MeetingAnalysisInputWatchRepository,
    private val input: CheckMeetingAnalysisInputHandler,
    private val autoRequest: RequestMeetingAnalysisHandler,
    private val notes: NoteWriteHandler,
    private val requests: MeetingAnalysisRequestRepository,
    private val legacy: AnalysisJobQueryDao,
    private val properties: AnalysisProperties,
    private val transactionTemplate: TransactionTemplate,
    private val batchSize: Int = BATCH_SIZE,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Volatile
    private var cursor: MeetingAnalysisInputWatchRepository.UnrequestedMeeting? = null

    @Volatile
    private var cycleEnd: Instant? = null

    @Volatile
    private var failures = ConcurrentHashMap<String, String>()

    @Volatile
    private var previousFailures: Map<String, String> = emptyMap()

    fun sweep(now: Instant): Int {
        val end = cycleEnd ?: startCycle(now.minus(properties.autoRequestGrace))
        val page = watch.findUnrequestedEnded(now.minus(LOOKBACK), end, cursor, batchSize)
        if (page.size < batchSize) cycleEnd = null else cursor = page.last()
        return page.count { withLogContext(LogContext.NOTE_ID to it.noteId) { visit(it, now) } }
    }

    private fun startCycle(end: Instant): Instant {
        cycleEnd = end
        cursor = null
        previousFailures = failures
        failures = ConcurrentHashMap()
        return end
    }

    private fun visit(meeting: MeetingAnalysisInputWatchRepository.UnrequestedMeeting, now: Instant): Boolean = try {
        val pending = input.pending(meeting.noteId)
        when {
            pending == null -> recover(meeting.noteId)
            meeting.endedAt.plus(properties.requestTimeout).isBefore(now) -> report(meeting.noteId, now)
            else -> false
        }
    } catch (error: RuntimeException) {
        val type = error.javaClass.simpleName
        failures[meeting.noteId] = type
        if (previousFailures[meeting.noteId] != type) {
            log.warn("회의 분석 입력 점검 실패: noteId={}, exception={}", meeting.noteId, type)
        }
        false
    }

    private fun recover(noteId: String): Boolean {
        if (!properties.autoRequest) return false
        val requestId = autoRequest.request(noteId) ?: return false
        log.info("회의 분석 자동 요청 복구 완료: noteId={}, requestId={}", noteId, requestId)
        return true
    }

    private fun report(noteId: String, now: Instant): Boolean {
        val reported = transactionTemplate.execute {
            if (notes.lockAllForShare(listOf(noteId)).isEmpty()) return@execute null
            if (requests.findLatestByNoteId(noteId) != null) return@execute null
            if (legacy.findLatestResultByNoteId(noteId) != null) return@execute null
            val pending = input.pending(noteId) ?: return@execute null
            pending.takeIf { watch.markOverdueReported(noteId, now) }
        } ?: return false
        log.error(
            "회의 분석 입력 준비 시한 초과: noteId={}, reason={}, detail={}",
            noteId,
            reported.reason,
            reported.detail,
        )
        return true
    }

    private companion object {
        val LOOKBACK: Duration = Duration.ofDays(1)
        const val BATCH_SIZE = 100
    }
}
