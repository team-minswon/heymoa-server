package com.heymoa.note.presentation.consumer

import com.heymoa.note.application.RecordNoteShareMailEventService
import io.awspring.cloud.sqs.annotation.SqsListener
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression
import org.springframework.stereotype.Component
import software.amazon.awssdk.services.sqs.model.Message
import tools.jackson.databind.json.JsonMapper

/**
 * SES 가 보낸 공유 메일 발송 이벤트(구성 세트 → SNS → SQS `heymoa-mail-events`)를 받아 수신자 상태에 반영합니다. outbox 봉투가
 * 아니라 SES 가 짓는 JSON 이라 [com.heymoa.outbox.presentation.consumer.SqsMessageListener] 와 따로 받고, 변환 없이 SQS 원문을
 * 받습니다.
 *
 * 읽을 수 없는 본문은 다시 받아도 같으니 남기고 버립니다. DB 오류처럼 다시 하면 될 수 있는 실패는 던져 재배달·DLQ 로 보냅니다.
 *
 * **두 플래그가 모두 켜져야 뜹니다.** 리스너 컨테이너가 기동에서 큐 주소를 찾으므로 큐가 없는 환경에서 켜면 앱이 안 뜹니다 —
 * 큐를 만든 뒤(`deploy/app/README.md`) `EMAIL_EVENTS_ENABLED` 를 켭니다.
 */
@Component
@ConditionalOnExpression("\${aws.sqs.listener.enabled:false} and \${email.events.enabled:false}")
class NoteShareMailEventListener(
    mapper: JsonMapper,
    private val recordNoteShareMailEvent: RecordNoteShareMailEventService,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    private val parser = SesMailEventParser(mapper)

    @SqsListener("\${aws.sqs.queues.mail-events}", maxConcurrentMessages = "2", maxMessagesPerPoll = "2")
    fun receive(message: Message) {
        val command = try {
            parser.parse(message.body())
        } catch (e: IllegalArgumentException) {
            log.warn(
                "메일 이벤트 무시: sqsMessageId={}, exception={}, reason=unreadable",
                message.messageId(),
                e.javaClass.simpleName,
            )
            return
        } ?: return
        recordNoteShareMailEvent(command)
    }
}
