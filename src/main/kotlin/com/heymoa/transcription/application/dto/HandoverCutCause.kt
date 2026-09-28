package com.heymoa.transcription.application.dto

/** 두 스트림 겹치기(APP-728)에서 옛 스트림을 자른 까닭. 로그의 `cause=` 와 지표 태그는 소문자 이름이다. */
enum class HandoverCutCause {
    /** 새 스트림이 문맥을 들은 뒤의 발화 끝. */
    ENDPOINT,

    /** 상한까지 발화 끝이 안 와 마지막 어절 앞에서. */
    CAP,

    /** 상한에서 새 스트림이 듣기 전부터 확정 전인 말이 있어 옛 스트림을 마무리한 끝에서. */
    UNCONFIRMED,

    /** 새 스트림이 따라오지 않아 옛 스트림을 마무리한 끝에서. */
    UNHEARD,

    /** 새 부착이 겹치기를 몰라(넘겨받았다고 안 적음) 곧바로 마무리한 끝에서. */
    LEGACY,

    /** 새 부착이 시한까지 안 붙어 마무리한 끝에서. */
    NO_SUCCESSOR,

    /** 브라우저가 옛 소켓을 먼저 닫아(옛 web·stop) 마무리한 끝에서. */
    SOCKET_CLOSED,

    /** 새 부착 쪽에서 센다. 자른 자리 없이 옛 서버가 살아 있다고 적기를 멈춰 가장 늦게 저장된 발화로 이었다. 행에 남기는 것이 없어 늘 published=false. */
    FROM_DEAD,
    ;

    val wire: String get() = name.lowercase()
}
