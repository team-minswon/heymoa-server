# APP-883 프로세스 종료 결합 검증

APP-882 AI 후보의 설치된 `.venv/bin/python`과 서버의 기존 Testcontainers를 사용하는 수동 QA입니다. 별도 의존성을 설치하거나 전역 source set을 변경하지 않습니다. 서버 작업 트리에서 실행합니다.

```sh
APP883_AI_WT=/path/to/app-882-ai APP883_QA_DIR="$PWD/docs/testing/app-883-coupled" ./gradlew --max-workers=2 --init-script "$PWD/docs/testing/app-883-coupled/init.gradle" test --tests com.heymoa.agentchat.application.AgentChatHeartbeatProcessIT
```

현재 AI의 실제 `ValkeyTurnHeartbeat`가 수락 전에 기록한 token을 서버의 실제 PostgreSQL에 저장합니다. 자식을 SIGKILL하고 기본 정책의 자연 만료를 기다린 뒤 실제 `FailStaleAgentChatTurnsService`와 조건부 DB 정산을 검사합니다. 키를 직접 삭제하거나 `Clock.systemUTC`의 시각을 옮기지 않습니다. 같은 시간 동안 지원 정보가 없는 턴은 실행 중으로 남아야 합니다. source set은 위 명령에만 추가되며 일반 전체 테스트에는 포함되지 않습니다.

확인한 표본은 서버 `4bed23ec`, AI `ee0a0908`의 실행입니다. 2026-10-05 UTC 기준 접수 `16:55:33.661889`, 강제 종료 `16:55:33.816755`, 자연 만료 관측 `16:56:18.812999`, 서버 정산 `16:56:33.768022`로 접수 이후 60,106ms, 강제 종료 이후 59,951ms였습니다. 지원 턴은 `FAILED/TURN_TIMEOUT`, 구 AI 접수 정보가 없는 턴은 `IN_PROGRESS`였고 QA 1개가 실패·오류·스킵 없이 통과했습니다. 이 표본은 실행 증거이며 코드 정책의 정본은 아닙니다.

유료 모델 호출, 전체 HTTP 시작·승인 경로, AI 잠금과 체크포인트 쓰기 차단, 운영 배포 및 실제 scheduler 주기는 이 검사에 포함하지 않습니다. 선택 202 응답의 HTTP 해석은 서버의 별도 실제 소켓 시험이 검증합니다. 이 검사는 watchdog을 직접 호출하므로 운영 scheduler의 실행 주기를 입증하지 않습니다. `APP883_COUPLED` 출력에는 접수·종료·만료·정산 시각과 실제 결과를 남깁니다.
