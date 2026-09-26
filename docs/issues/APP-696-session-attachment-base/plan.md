# 전사 세션·부착 구조와 재부착 경로 이관 — 구현 순서

- 이슈: [APP-696](https://linear.app/minswon/issue/APP-696)
- 이슈 초안: docs `projects/PRO-51-실시간-전사-끊김-복구/docs/issues/PRO-51-I01-server-redesign-base.md`
- 프로젝트 브랜치: `pro-51/realtime-transcript-resilience` ← `dev`(881d326a)
- APP 브랜치: `feature/app-696/session-attachment-base` ← 프로젝트 브랜치
- 병합: APP → 프로젝트 브랜치 로컬 squash (PR 없음)
- 검증: `./gradlew spotlessCheck build`

## 순서

1. `실험/전사-재설계`(972ec4da)의 커밋 15개를 순서대로 cherry-pick 한다. `[실험]` 접두어는 뗀다.
2. APP-694 와 충돌을 푼다. 뜻은 dev 그대로 — 녹음 중(열린 세션이 있고 만료된 READY 가 아님)이면
   회의 종료는 409 `MEETING_RECORDING`. 재설계의 세션 모델에 맞춰 판정만 옮긴다.
   리스 기준 판정은 APP-697 몫이라 여기서 바꾸지 않는다.
3. 옮기며 실험 흔적(임시 주석, 쓰지 않는 설정)을 정리한다. 동작은 바꾸지 않는다.
4. `asyncapi.yml` 을 코드의 STOMP 메시지와 맞춘다.
5. `V20260925_1611__transcription_attachment_epoch.sql` 이 기존 행 값을 지키고, 옛 쓰기 모양
   (epoch 기본 0, 유일 (session, epoch, seq))이 충돌하지 않는지 IT 로 본다.
6. `./gradlew spotlessCheck build` 초록 뒤 프로젝트 브랜치로 squash.

## 안 하는 것

- 정책 변경(창·판정·S1·로그) — APP-697 이후 이슈
