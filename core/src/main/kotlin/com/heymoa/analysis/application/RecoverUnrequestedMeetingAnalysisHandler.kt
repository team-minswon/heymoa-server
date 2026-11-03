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

/**
 * 종료했는데 분석 요청이 없는 회의를 1분마다 다시 봅니다(APP-1482). 자동 요청은 커밋 뒤 계기(종료·봉인·반영 완료)만 부르므로, 마지막
 * 계기가 사라지면(실행기 거절, 반영 커밋 뒤 요청 전 프로세스 종료) 입력이 준비돼도 요청이 영영 안 생깁니다. 같은 runId 재전송은 끝난 run 을
 * 돌려줄 뿐 계기를 다시 내지 않습니다.
 *
 * - 준비됐으면 자동 요청을 다시 부릅니다. 노트 잠금 안의 재판정과 중복 방지는 [RequestMeetingAnalysisHandler.request] 가 그대로 합니다.
 * - 종료 뒤 [AnalysisProperties.requestTimeout] 이 지나도 준비 전이면 화면은 다시 요청할 수 없는 분석 실패입니다. 사람이 봐야 하므로
 *   노트마다 한 번 ERROR 를 남깁니다(Grafana `heymoa error logs` → Slack). 한 번은 표 행의 INSERT 충돌이 server 여러 대·재기동에도 지킵니다.
 */
@Component
class RecoverUnrequestedMeetingAnalysisHandler(
    private val watch: MeetingAnalysisInputWatchRepository,
    private val input: CheckMeetingAnalysisInputHandler,
    private val autoRequest: RequestMeetingAnalysisHandler,
    private val notes: NoteRepository,
    private val properties: AnalysisProperties,
    private val transactionTemplate: TransactionTemplate,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 복구한 요청과 새로 알린 시한 초과를 합한 수. */
    fun sweep(now: Instant): Int = // ponytail: 종료 1일 안만 본다. 그보다 오래 멈춘 회의는 이미 알렸거나(시한 12분) 서버가 하루 넘게 멈춘 경우다
        watch.findUnrequestedEnded(now.minus(LOOKBACK), now.minus(properties.autoRequestGrace), BATCH_SIZE)
            .count { withLogContext(LogContext.NOTE_ID to it.noteId) { visit(it, now) } }

    private fun visit(meeting: MeetingAnalysisInputWatchRepository.UnrequestedMeeting, now: Instant): Boolean = try {
        // ponytail: 준비 전으로 멈춘 회의는 조회 창 안에서 매 분 원본을 다시 읽는다. 그런 회의는 드물어서 그대로 둔다
        val pending = input.pending(meeting.noteId)
        when {
            pending == null -> recover(meeting.noteId)
            meeting.endedAt.plus(properties.requestTimeout).isBefore(now) -> report(meeting.noteId, pending, now)
            else -> false
        }
    } catch (error: RuntimeException) {
        log.warn("회의 분석 입력 점검 실패: noteId={}, exception={}", meeting.noteId, error.javaClass.simpleName)
        false
    }

    private fun recover(noteId: String): Boolean {
        if (!properties.autoRequest) return false
        val requestId = autoRequest.request(noteId) ?: return false
        log.info("회의 분석 자동 요청 복구 완료: noteId={}, requestId={}", noteId, requestId)
        return true
    }

    private fun report(noteId: String, pending: CheckMeetingAnalysisInputHandler.Pending, now: Instant): Boolean {
        // 삭제와 겹치는 쓰기다. 노트를 잠근 뒤 있으면 적는다(rule architecture 「삭제와 겹치는 쓰기」)
        val first = transactionTemplate.execute {
            notes.lockAllForShare(listOf(noteId)).isNotEmpty() && watch.markOverdueReported(noteId, now)
        } == true
        if (first) {
            log.error(
                "회의 분석 입력 준비 시한 초과: noteId={}, reason={}, detail={}",
                noteId,
                pending.reason,
                pending.detail,
            )
        }
        return first
    }

    private companion object {
        val LOOKBACK: Duration = Duration.ofDays(1)
        const val BATCH_SIZE = 100
    }
}
