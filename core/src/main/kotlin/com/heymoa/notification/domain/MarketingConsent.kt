package com.heymoa.notification.domain

import java.time.Instant

/**
 * 광고성 정보(제품 소식·혜택 메일) 수신 동의(APP-1392). 기본은 동의하지 않음이다(옵트인). [changedAt] 은 마지막으로 동의하거나
 * 철회한 시각이고 한 번도 바꾼 적이 없으면 null 이다. 서비스 알림 설정과 별개라 「기본값으로 되돌리기」·수신거부 링크가 바꾸지 않는다.
 */
data class MarketingConsent(val agreed: Boolean = false, val changedAt: Instant? = null)
