-- APP-743: V20260928_1228 은 살아 있음 행을 지우지 않아 넘김을 겪은 세션마다 한 줄이 영구히 남았다. 이제 넘김을 마친 옛 부착·넘기기를
-- 거둔 새 부착·세션을 끝낸 쪽이 지운다. 이미 쌓인 행은 ACTIVE 가 아닌 세션과 없는 세션의 것만 지운다 — ACTIVE 세션의 행은 지금 넘기는
-- 중일 수 있고, 행이 없으면 새 부착은 옛 서버가 멎었는지 몰라 자른 자리를 시한까지 기다린다.
--
-- 되돌리기: 없음(지운 행은 읽히지 않던 것이다).
DELETE
FROM transcription_handover_alive a
WHERE NOT EXISTS (SELECT 1
                  FROM transcription_sessions s
                  WHERE s.id = a.session_id
                    AND s.status = 'ACTIVE');
