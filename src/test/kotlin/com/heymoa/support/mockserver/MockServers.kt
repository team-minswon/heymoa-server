package com.heymoa.support.mockserver

import okhttp3.mockwebserver.MockWebServer

object MockServers {
    val ai: MockWebServer = MockWebServer().apply { start() }

    val oauth: MockWebServer = MockWebServer().apply { start() }

    val pyannote: MockWebServer = MockWebServer().apply { start() }
}
