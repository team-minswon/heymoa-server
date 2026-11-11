package com.heymoa.billing.application.exception

import com.heymoa.shared.domain.BaseException

/** 이번 기간의 녹음 제공량이 남지 않아 새 녹음을 시작할 수 없다. 화면이 요금제 안내를 띄운다(APP-1562). */
class RecordingQuotaExceededException(message: String? = null) : BaseException(message)
