package com.heymoa.auth.application

import com.heymoa.shared.application.AgentChatPurgePort
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * `USER_DELETED` 소비(PRO-69, APP-1382). 아웃박스 발행 트랜잭션 안에서 남은 개인 데이터를 지운다. 개인 채팅은 대화를 지우는 하나의
 * 길([AgentChatPurgePort])로 지운다 — 하위 행·`CHAT_DELETED`·도는 턴 취소가 직접 삭제와 같다(APP-1415). 이미 끝났으면 아무것도 안
 * 한다(멱등). 실패하면 아웃박스가 재시도하고 실패 지표에 잡힌다.
 *
 * 탈퇴 요청 트랜잭션이 이미 한 것: 로그인 수단·이메일·사진 삭제, 세션 폐기, 데스크톱 흐름 삭제, 멤버 행 삭제와 위임·연동 회수, 나간
 * 워크스페이스의 본인 채팅 삭제. 여기 남는 채팅은 그 전에 떠난 워크스페이스의 것과 삭제 중인 워크스페이스의 것이다.
 */
@Component
class PurgeDeletedUserHandler(
    private val store: UserDataPurgePort,
    private val chats: AgentChatPurgePort,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional(propagation = Propagation.MANDATORY)
    fun purge(userId: String) {
        if (!store.lockUnpurged(userId)) return
        val chatCount = chats.deleteAllOfUser(userId)
        store.purge(userId, clock.instant())
        log.info("탈퇴 개인 데이터 정리 완료: userId={}, chatCount={}", userId, chatCount)
    }
}
