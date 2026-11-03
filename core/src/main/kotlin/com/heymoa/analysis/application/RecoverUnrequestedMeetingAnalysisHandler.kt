package com.heymoa.analysis.application

import com.heymoa.note.application.NoteRepository
import com.heymoa.shared.application.LogContext
import com.heymoa.shared.application.withLogContext
import com.heymoa.shared.infra.AnalysisProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/**
 * 종료했는데 분석 요청이 없는 회의를 1분마다 다시 봅니다(APP-1482). 자동 요청은 커밋 뒤 계기(종료·봉인·반영 완료)만 부르므로, 마지막
 * 계기가 사라지면(실행기 거절, 반영 커밋 뒤 요청 전 프로세스 종료) 입력이 준비돼도 요청이 영영 안 생깁니다. 같은 runId 재전송은 끝난 run 을
 * 돌려줄 뿐 계기를 다시 내지 않습니다.
 *
 * - 준비됐으면 자동 요청을 다시 부릅니다. 노트 잠금 안의 재판정과 중복 방지는 [RequestMeetingAnalysisHandler.request] 가 그대로 합니다.
 * - 종료 뒤 [AnalysisProperties.requestTimeout] 이 지나도 준비 전이면 화면은 다시 요청할 수 없는 분석 실패입니다. 사람이 봐야 하므로
 *   노트마다 한 번 ERROR 를 남깁니다(Grafana `heymoa error logs` → Slack). 한 번은 표 행의 INSERT 충돌이 server 여러 대·재기동에도 지킵니다.
 *
 * 한 tick 에 [batchSize] 건씩 키셋으로 넘깁니다. 한 바퀴는 시작할 때 정한 종료 상한까지만 돌고, 덜 찬 쪽이 나오면 처음으로 돌아갑니다.
 * 준비 전으로 남는 회의가 앞을 막아도, 뒤로 새 후보가 계속 생겨도 창 안의 회의를 모두 차례로 봅니다. 커서는 인스턴스 메모리라
 * 재기동하면 처음부터 다시 돕니다. 한 인스턴스에서는 스케줄러 스레드 하나만 부릅니다.
 */
@Component
class RecoverUnrequestedMeetingAnalysisHandler(
    private val watch: MeetingAnalysisInputWatchRepository,
    private val input: CheckMeetingAnalysisInputHandler,
    private val autoRequest: RequestMeetingAnalysisHandler,
    private val notes: NoteRepository,
    private val requests: MeetingAnalysisRequestRepository,
    private val legacy: AnalysisJobQueryDao,
    private val properties: AnalysisProperties,
    private val transactionTemplate: TransactionTemplate,
    private val batchSize: Int = BATCH_SIZE,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Volatile
    private var cursor: MeetingAnalysisInputWatchRepository.UnrequestedMeeting? = null

    /** 이번 바퀴의 종료 상한. 바퀴를 시작할 때 정해, 그 뒤에 생긴 후보가 바퀴를 끝없이 늘이지 않게 한다. */
    @Volatile
    private var cycleEnd: Instant? = null

    /**
     * 이번·지난 바퀴의 노트별 실패 유형. 같은 실패가 바퀴마다 이어지면 유형이 바뀔 때만 적는다(rule logging 「폴링·스케줄러」).
     * 바퀴마다 갈아 끼워 두 바퀴치만 남는다 — 성공했거나 창을 벗어난 노트는 다음 바퀴에 사라진다.
     */
    @Volatile
    private var failures = ConcurrentHashMap<String, String>()

    @Volatile
    private var previousFailures: Map<String, String> = emptyMap()

    /** 복구한 요청과 새로 알린 시한 초과를 합한 수. */
    fun sweep(now: Instant): Int {
        val end = cycleEnd ?: startCycle(now.minus(properties.autoRequestGrace))
        // ponytail: 종료 1일 안만 본다. 그보다 오래 멈춘 회의는 이미 알렸거나(시한 12분) 서버가 하루 넘게 멈춘 경우다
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
        // ponytail: 준비 전으로 멈춘 회의는 창 안에서 돌 때마다 원본을 다시 읽는다. 그런 회의는 드물어서 그대로 둔다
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

    /**
     * 노트를 `FOR SHARE` 로 잠근 뒤 다시 봅니다. 반영 적용과 요청 보관은 노트를 `FOR UPDATE` 로 잡으므로, 잠금 밖에서 준비 전으로 본 사이
     * 반영이 끝나고 요청이 생겼으면 여기서 보입니다. 삭제된 노트·옛 결과가 있는 노트(흐름 상태가 해당 없음)도 알리지 않습니다.
     */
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
