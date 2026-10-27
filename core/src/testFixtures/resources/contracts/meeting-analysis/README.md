# 회의 분석 요청·callback 교환 fixture

요청은 server `c14fcbe2`의 `MeetingAnalysisPayloadFactory`를 선택 PostgreSQL fixture에서 실행해 보관한 본문이다. export 과정에서 유효하지 않은 합성 requestId·runId 두 곳만 실제 TSID 생성기로 고쳤다. 실제 사용자 데이터나 토큰은 없다.

callback과 receipt는 이 요청을 수정 없이 AI 실제 FastAPI route·PgMeetingRuns·PgSingleFlight·PgMeetingAnalysisProgress·notifier에 넣어 생성했다. 모델 응답만 합성 어댑터를 사용했다. AI 구현은 PRO 브랜치 `65dad9a`, 계약은 docs main `b43a3f5`다.

각 request/callback/receipt 파일은 교환 당시 바이트 그대로다. 서버 수신 테스트는 보관 요청에 이 callback을 실제 HTTP로 두 번 전달하고, 뒤늦은 receipt도 입력 버전과 결과를 덮지 않는지 확인한다. 원본 읽기·요청 보관 자체의 검증은 `MeetingAnalysisRequestIT`가 맡는다. 이 fixture만으로 실제 모델 품질이나 PRO-34 제품 전체 통합을 주장하지 않는다.

`english-language.request.json`은 APP-1299의 `MeetingAnalysisRequestIT`에서 영어 계정으로 회의를 시작한 뒤 실제 캡처 경로로 생성한 별도 요청입니다. 최상위 언어 전달을 확인하며, AI callback·receipt 교환은 아직 수행하지 않았습니다. 기존 교환 fixture 셋은 변경하지 않습니다.
