#!/usr/bin/env python3
"""WebSocket·STOMP 접속 점검 (APP-996 롤백 리허설). 표준 라이브러리만 쓴다.

사용: ws-check.py <포트>   # local 프로파일의 access-token 비밀값으로 HS256 JWT 를 만들어 쿠키로 보낸다
출력: 쿠키 없음 → 거절 상태줄 / 쿠키 있음 → 101 + STOMP CONNECTED 첫 줄. 모두 통과해야 종료 코드 0.
"""
import base64, hashlib, hmac, json, os, socket, struct, sys, time

SECRET = b"access-token-jwt-secret-12345678901234567890-!@#$%^&*()"  # application.yml local 문서의 값
port = int(sys.argv[1])

def b64(b): return base64.urlsafe_b64encode(b).rstrip(b"=")
def jwt():
    now = int(time.time())
    h = b64(json.dumps({"alg": "HS256", "typ": "JWT"}).encode())
    p = b64(json.dumps({"sub": "0000000000000", "token_type": "access", "iat": now, "exp": now + 600}).encode())
    return (h + b"." + p + b"." + b64(hmac.new(SECRET, h + b"." + p, hashlib.sha256).digest())).decode()

def handshake(cookie):
    s = socket.create_connection(("localhost", port), timeout=5)
    key = base64.b64encode(os.urandom(16)).decode()
    req = (f"GET /ws/transcriptions HTTP/1.1\r\nHost: localhost:{port}\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
           f"Sec-WebSocket-Key: {key}\r\nSec-WebSocket-Version: 13\r\nOrigin: http://localhost:3000\r\n")
    if cookie: req += f"Cookie: access_token={cookie}\r\n"
    s.sendall((req + "\r\n").encode())
    buf = b""
    while b"\r\n\r\n" not in buf:
        d = s.recv(4096)
        if not d: break
        buf += d
    head, _, rest = buf.partition(b"\r\n\r\n")
    return s, head.split(b"\r\n")[0].decode(), rest

def send_text(s, text):
    data = text.encode(); mask = os.urandom(4)
    hdr = bytes([0x81, 0x80 | len(data)]) + mask  # 길이 < 126 만 쓴다
    s.sendall(hdr + bytes(b ^ mask[i % 4] for i, b in enumerate(data)))

def recv_text(s, rest):
    buf = rest
    while len(buf) < 2 or len(buf) < 2 + (buf[1] & 0x7F):
        d = s.recv(4096)
        if not d: break
        buf += d
    n = buf[1] & 0x7F
    return buf[2:2 + n].decode(errors="replace")

_, status, _ = handshake(None)
print("쿠키 없음:", status)
ok_reject = " 401 " in status or " 403 " in status
s, status, rest = handshake(jwt())
print("쿠키 있음:", status)
ok_up = " 101 " in status
frame = ""
if ok_up:
    send_text(s, "CONNECT\naccept-version:1.2\nheart-beat:0,0\n\n\x00")
    frame = recv_text(s, rest)
    print("STOMP 응답 첫 줄:", frame.split("\n")[0])
sys.exit(0 if ok_reject and ok_up and frame.startswith("CONNECTED") else 1)
