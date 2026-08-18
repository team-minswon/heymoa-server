package com.heymoa.diarization.infra.ffmpeg

/** FLAC 인코딩이 실패했다 (APP-419). 원인은 ffmpeg 의 stderr 에 있다. */
class FlacEncodingException(message: String) : RuntimeException(message)
