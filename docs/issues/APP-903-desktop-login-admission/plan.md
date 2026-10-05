# APP-903 데스크톱 로그인 시작 요청이 제한 없이 DB에 쌓입니다

입력: docs `docs/app-903/desktop-login-admission @ f5bfa52`의 PRO-55 spec/APP-903/spec.md.

1. 공개 start의 저장 직전에 Valkey 원자 IP·전역 제한과 실패 시 차단을 적용합니다. 신뢰 IP는 기존 clientIpOf를 사용합니다.
2. 예외 응답을 429·Retry-After 또는 503으로 매핑하고 REST Docs로 계약을 생성합니다.
3. 만료 삭제에 SKIP LOCKED를 적용하고 짧은 트랜잭션을 제한된 횟수·시간 동안 반복합니다.
4. 허용·거부·장애, 정리 삭제량·시간·실패, 만료 backlog·최장 지연 지표를 추가합니다.
5. 실제 Valkey 다중 제한기와 PostgreSQL 락 경쟁, 저장 전 거부·장애, 정리 상한 및 PKCE 회귀를 검증합니다. 전체 빌드·계약 생성과 코드 리뷰 후 통합합니다.

운영 요청량·DB 증가량은 측정하지 않았습니다. 운영 DB 직접 정리는 하지 않습니다. 배포 후 신규 admission 결과와 backlog가 수렴하는지 확인합니다.
