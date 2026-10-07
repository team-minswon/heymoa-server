-- APP-730: 콜백을 계약 위반으로 거절(400)하면 그 시각과 깨진 규칙·필드 경로를 남긴다. 흐름 상태가 이것을 보고
-- 상한을 기다리지 않고 곧바로 분석 실패로 본다. 본문과 필드 값은 담지 않는다. 기존 행은 거절 기록이 없으므로 NULL 그대로다.
-- 되돌리려면 두 열을 지우면 된다 — 흐름 상태는 다시 상한(analysis.request-timeout)만 본다.
ALTER TABLE meeting_analysis_requests
  ADD COLUMN rejected_at TIMESTAMP(6) WITH TIME ZONE,
  ADD COLUMN rejection   TEXT;
