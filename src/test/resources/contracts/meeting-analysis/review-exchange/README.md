# 검토본과 평가 부분 재생성의 실제 교환

server `6a98c509`에서 내보낸 검토본 요청을 실제 AI route·PG 실행에 접수했다. AI의 최초 관계 성공·평가 합성 실패 callback을 서버 실제 HTTP로 저장한 뒤 첫 평가 재시도 요청을 발급했다. 그 실패 callback을 저장한 뒤 두 번째 평가 재시도를 발급했고 성공 callback까지 같은 서버 PG 실행에서 저장했다. AI도 같은 PG 실행을 유지했으며 inputVersion seed나 AI 보관 결과 복제를 사용하지 않았다. 모델 응답은 합성 어댑터다.

request·callback·receipt 9개는 교환한 바이트 그대로다. source 파일은 최초 요청을 내보낼 때의 서버 저장 사실이며 AI wire가 아니다. 서버 fixture는 이 합성 원본·검토본을 PG에 복원하고 실제 source 조회 결과와 전체 동일성을 확인한다. 그 뒤 callback을 각각 두 번 수신하고 지연 receipt를 기록하며, 실제 Capture 서비스가 발급하는 두 부분 요청을 교환 본문과 바이트 단위로 대조한다. 일반 회귀 테스트는 보관 파일만 읽으며 다른 프로세스나 파일 생성을 기다리지 않는다.

최초 AI runId는 `0RJ5BAE12SP5P`, 관계 resultVersion은 `0RJ5BAE3QPBD6`이다. 두 재시도의 retainedResults가 모두 이 원래 성공 참조를 유지한다. 중간 실행 `0RJ5CFB1GP4DH`는 평가 실패이고 마지막 `0RJ5CFF1X8C7D`는 평가 성공이다. 실제 REVIEW 참조 context도 수신·보관했다.

이 근거는 검토본 요청·callback·부분 재생성 교환을 검증한다. public 검토 화면, watchdog, 프로젝트 승인 통합이나 실제 모델 품질 검증을 뜻하지 않는다.
