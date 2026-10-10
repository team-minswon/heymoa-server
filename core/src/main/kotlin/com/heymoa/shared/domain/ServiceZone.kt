package com.heymoa.shared.domain

import java.time.ZoneId

/** 서비스가 「오늘」과 표시 시각을 정하는 시간대입니다. 사용자는 한국에 있습니다. */
val SERVICE_ZONE: ZoneId = ZoneId.of("Asia/Seoul")
