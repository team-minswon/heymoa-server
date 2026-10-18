-- 회의 맥락(PRO-61, APP-1188). 사용자가 적은 주제(한 줄)와 배경(여러 줄)을 전사 인식에 싣는다.
-- 널 허용 열 둘만 더하고 기존 행은 비어 있다(값을 덮지 않는다). 되돌리려면 두 열을 DROP 하면 된다.
ALTER TABLE notes
  ADD COLUMN context_topic      VARCHAR(200),
  ADD COLUMN context_background VARCHAR(1000);
