# APP-716 전사 SLI 보정 — 계획

## 1. 드문 계열 0 사전 등록
- `TranscriptionMetrics` 생성 때 `Metrics.globalRegistry` 의 카운터 전 태그 조합에 `increment(0.0)` 한다. OTel 브릿지는 meter 생성이 아니라 add 때 계열을 내므로 만들기만 하면 안 된다(codex).
- 태그 값은 enum 에서 뽑는다: `TranscriptionSessionEndReason`, `RecordingSeal`, `TranscriptGap.Kind`(소문자), `ReconnectReason`(INITIAL 제외, wire).
- 타이머는 표본 없이 계열을 못 낸다. 재부착 SLO 비율은 0 으로 미리 낸 카운터 `transcription.reattach.completed{reason, slo=met|missed}`(3초 경계)로 본다. `final.latency`·`session.duration` 은 첫 표본이 여전히 빠진다.

## 2. 재부착 체감 시간 `transcription.reattach.duration{reason}`
- 후보 비교
  - (a) web 이 reattach 받은 시각부터 재 보내기: 이미 그렇게 한다(`disconnectedSince ??= now` → connect 시작 때 경과). 드레인이면 connect 를 곧바로 시작해 ~0. 빠진 것은 새 소켓 핸드셰이크와 서버 부착 처리.
  - (b) 옛 서버가 reattach 시각을 DB 에 적고 새 서버가 now − 그 시각: 새 열·마이그레이션·드레인 중 UPDATE, 서버 간 시계 차, 서버 지시 재부착만 덮는다.
  - (c) 채택: web 이 보낸 `disconnectedMs` + 이 서버에서 WebSocket 이 열린 뒤 connected 를 낼 때까지. 둘 다 한 호스트 안의 경과라 시계 차가 없고, 모든 까닭에 같은 정의다. 빠지는 것은 브라우저→ALB TCP·TLS·업그레이드 왕복뿐(과소 추정).
- connected 를 넘기지 못한 부착은 재지 않는다(브라우저가 다시 두드린 시도가 이어진 끊김을 한 표본으로 잰다).
- 순서: `TranscriptionSocketRegistry` 가 열린 시각을 든다 → 컨트롤러가 `ReconnectReport.socketOpenedAt` 로 넘긴다 → 핸들러가 connected 뒤 기록한다.
- `reattach.gap` 은 그대로 둔다(브라우저 몫). `reattach.duration − reattach.gap` = 서버 몫.

## 검증
- 테스트 먼저: 0 등록(전역에서 계열을 지운 뒤 생성), 체감 시간 합, 첫 부착·끊김 미보고·돌려보냄은 안 잼, 레지스트리 열린 시각, 컨트롤러 전달.
- `./gradlew spotlessCheck build`
