package com.heymoa.notification.application

import com.heymoa.notification.application.dto.UnsubscribeToken
import com.heymoa.notification.domain.NotificationKind

/** 수신거부 링크의 서명 토큰을 만들고 검증해 푼다. 상태를 저장하지 않는다. 구현은 api 의 `UnsubscribeTokenCodec` 다. */
interface UnsubscribeTokenPort {
    /** [version] 은 사용자별 무효화 번호(`NotificationSettings.unsubscribeTokenVersion`)다. 서명 키가 없으면 [IllegalStateException]. */
    fun issue(userId: String, kind: NotificationKind, version: Int): String

    /** 서명·키 번호·용도·종류를 확인한다. 어긋나면 이유를 담은 [com.heymoa.notification.application.exception.InvalidUnsubscribeTokenException]. */
    fun read(token: String): UnsubscribeToken
}
