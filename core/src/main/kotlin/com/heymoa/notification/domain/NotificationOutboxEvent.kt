package com.heymoa.notification.domain

/** notification 이 아웃박스로 내보내는 이벤트. 아웃박스는 이 목록을 모른다. */
enum class NotificationOutboxEvent {
    /** 광고성 정보 수신 동의·철회 확인 메일(APP-1392). 봉투에 그 변경(동의 여부·일시)을 싣고, 소비자가 수신자를 다시 읽는다. */
    MARKETING_CONSENT_MAIL_REQUESTED,
}
