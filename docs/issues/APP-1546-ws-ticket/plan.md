# APP-1546 실시간 소켓 연결 티켓 — 계획

정본: docs `projects/PRO-74-server-안정화와-구조-정리/spec/APP-1546/spec.md`

## 단계

1. core 포트 `RealtimeTicketPort`(발급·검사, 거절 이유).
2. api 구현 `RealtimeTicketCodec`: HS256, `sub`·`aud=ws`·`iat`·`exp(30초)`·`jti`. 키는 접근 토큰 비밀값으로 `heymoa-realtime-ticket-v1` 을 HMAC 한 파생 키. 만료 여유 0, 탈퇴 사용자 거절. 거절은 WARN(이유만)과 `heymoa.realtime.ticket.rejected{reason}`.
3. `POST /v1/realtime/tickets` → `AppResponse.success({ticket, expiresAt})`.
4. `RealtimeTicketAuthenticationFilter`(빈 아님)를 쿠키 체인의 bearer 필터 앞에 둔다. `/ws/transcriptions` 에 `ticket` 쿼리가 있을 때만 돈다. `CookieBearerTokenResolver` 는 그 요청에서 쿠키를 읽지 않는다.
5. 루트 `asyncapi.yml` 연결 인증 설명, `./gradlew clean openapi3`.

## 파일

- `core/.../auth/application/RealtimeTicketPort.kt`
- `api/.../auth/infra/jwt/RealtimeTicketCodec.kt`
- `api/.../auth/presentation/api/RealtimeTicketController.kt`, `dto/RealtimeTicketResponse.kt`
- `api/.../auth/presentation/api/security/RealtimeTicketAuthenticationFilter.kt`
- `api/.../common/presentation/api/security/SecurityConfig.kt`, `CookieBearerTokenResolver.kt`
- `realtime/src/testFixtures/.../stomp/TranscriptionSocket.kt`(`ticket` 인자)

## 시험

- `RealtimeTicketCodecTest`: 유효·만료·변조·다른 aud·탈퇴, 접근 토큰↔티켓 상호 거절, 거절 지표.
- `RealtimeTicketAuthenticationFilterTest`, `CookieBearerTokenResolverTest`(티켓이 있으면 쿠키 무시).
- `RealtimeTicketControllerDocsTest`(openapi 생성).
- `TranscriptionStompControllerApiTest`: 티켓만으로 연결, 깨진 쿠키+티켓 연결, 만료 티켓·접근 토큰 티켓은 유효 쿠키가 있어도 거절, 티켓을 쿠키로 넣은 REST 401. 쿠키만 연결은 기존 시험.
