package com.heymoa.support.elevenlabs

import java.io.Closeable
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList

/**
 * upstream 앞에 끼워 두고 **RST로 끊을 수 있는** TCP 릴레이.
 *
 * close 핸드셰이크 없이 죽는 연결(provider 프로세스 사망·중간 프록시 절단)을 만들기 위한
 * 것입니다. MockWebServer로는 안 됩니다 — 서버측 `WebSocket.cancel()`은 OkHttp 안에서 NPE가
 * 나고, `shutdown()`은 close frame을 보내 클라이언트에 `onClose`로 도착합니다. 재연결 판정이
 * `onClose`(정상 종료)와 `onError`(transport 사망)를 가르므로 그 차이가 그대로 테스트의 차이입니다.
 */
class AbruptTcpRelay(upstream: URI) : Closeable {
    private val upstreamHost = upstream.host
    private val upstreamPort = upstream.port
    private val listener = ServerSocket(0)
    private val open = CopyOnWriteArrayList<Socket>()

    @Volatile
    private var accepting = true

    /** accept 루프가 죽은 원인. 테스트가 매달리는 대신 이것을 보고 실패하게 합니다. */
    @Volatile
    var failure: Throwable? = null
        private set

    init {
        Thread {
            while (accepting) {
                // 루프 몸통 전체를 감쌉니다. upstream connect가 던지면 이 스레드만 조용히 죽고
                // `accepting`은 true로 남아 테스트는 아무 신호 없이 연결 대기에서 멈춥니다.
                val relayed = runCatching {
                    val downstream = listener.accept()
                    val up = Socket().apply { connect(InetSocketAddress(upstreamHost, upstreamPort)) }
                    open += downstream
                    open += up
                    pump(downstream, up)
                    pump(up, downstream)
                }
                if (relayed.isFailure) {
                    if (accepting) failure = relayed.exceptionOrNull()
                    break
                }
            }
        }.apply { isDaemon = true }.start()
    }

    /** accept 루프가 죽었으면 그 원인으로 실패시킵니다. */
    fun requireAlive() {
        failure?.let { error("AbruptTcpRelay accept 루프가 죽었습니다: $it") }
    }

    /** 릴레이를 지나도록 upstream 경로·쿼리를 유지한 ws:// 주소. */
    fun endpoint(path: String): URI = URI.create("ws://127.0.0.1:${listener.localPort}$path")

    /**
     * 열려 있는 연결을 RST로 끊는다. `SO_LINGER=0`이면 close가 FIN 대신 RST를 보내므로
     * 클라이언트에는 close frame 없는 사망으로 보인다.
     */
    fun kill() {
        open.forEach { socket ->
            runCatching { socket.setSoLinger(true, 0) }
            runCatching { socket.close() }
        }
        open.clear()
    }

    override fun close() {
        accepting = false
        kill()
        runCatching { listener.close() }
    }

    private fun pump(from: Socket, to: Socket) {
        Thread {
            runCatching { from.getInputStream().copyTo(to.getOutputStream()) }
        }.apply { isDaemon = true }.start()
    }
}
