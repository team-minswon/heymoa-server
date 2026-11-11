#!/usr/bin/env python3
"""결제 「결과 불명 복구」·거래 대사 재현 하네스 (PRO-75, APP-1557·APP-1561). Python 3 표준 라이브러리만 씁니다.

실행마다 전용 Postgres·Valkey 컨테이너, 독립 fake PG(sqlite), 앱 child JVM(bootJar)을 새로 띄우고 끝나면 모두 지웁니다.
앱은 SIGKILL 로 죽였다 다시 띄울 수 있습니다. 결과는 evidence/<runId>/manifest.json 과 정제한 로그 요약으로 남깁니다.

저장소 루트에서:  python3 -I docs/issues/PRO-75-billing/harness/harness.py all
"""
import argparse
import base64
import hashlib
import hmac
import json
import os
import random
import re
import shutil
import signal
import socket
import sqlite3
import subprocess
import sys
import tempfile
import threading
import time
import traceback
import urllib.error
import urllib.parse
import urllib.request
import uuid
from datetime import datetime, timezone
from pathlib import Path

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[3]
EVIDENCE = HERE.parent / 'evidence'
FAKE_PG = HERE.parent / 'fake-pg' / 'fake_pg.py'
JAR = REPO / 'build' / 'libs' / 'heymoa-server-0.0.1-SNAPSHOT.jar'

# local 프로필 값(application.yml 의 local 문서). 시험용 비밀값이라 실제 비밀이 아닙니다
ACCESS_TOKEN_SECRET = 'access-token-jwt-secret-12345678901234567890-!@#$%^&*()'
FAKE_SECRET = 'test_sk_fake_a'
FAKE_MID = 'FAKE_MID_A'
PRODUCT_VERSION = 'TEST_MONTHLY_V1'
AGREEMENT_VERSION = 'BILLING_TEST_V1'
WORKSPACE_NAME = '결제하네스'
CROCKFORD = '0123456789ABCDEFGHJKMNPQRSTVWXYZ'
SCENARIOS = ['A1', 'A2', 'A3', 'A4', 'A5', 'B1', 'R1', 'R2']
# 앱 fake 어댑터가 선언하는 상점(billing.fake.merchant-id 기본값). fake 서버 장부의 FAKE_MID 와 다른 이름이다
APP_MID = 'heymoa-fake'
# FakePgTransactionLister.requestContractVersion
TRANSACTIONS_CONTRACT = 'fake-transactions-v1'


def tsid():
    """13자 TSID(Crockford base32, 64비트). 앱이 만든 값과 같은 꼴입니다."""
    n = (int(time.time() * 1000) - 1577836800000) << 22 | random.getrandbits(22)
    return ''.join(CROCKFORD[(n >> (60 - 5 * i)) & 0x1F] if i else CROCKFORD[n >> 60 & 0xF] for i in range(13))


def free_port():
    with socket.socket() as s:
        s.bind(('127.0.0.1', 0))
        return s.getsockname()[1]


def b64(b):
    return base64.urlsafe_b64encode(b).rstrip(b'=').decode()


def access_token(user_id):
    now = int(time.time())
    head = b64(json.dumps({'alg': 'HS256'}).encode())
    body = b64(json.dumps({'sub': user_id, 'token_type': 'access', 'iat': now, 'exp': now + 3600}).encode())
    sig = b64(hmac.new(ACCESS_TOKEN_SECRET.encode(), f'{head}.{body}'.encode(), hashlib.sha256).digest())
    return f'{head}.{body}.{sig}'


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *a, **k):
        return None


OPENER = urllib.request.build_opener(NoRedirect)


def http(method, url, body=None, cookie=None, timeout=30):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(url, data=data, method=method)
    if data is not None:
        req.add_header('Content-Type', 'application/json')
    if cookie:
        req.add_header('Cookie', f'access_token={cookie}')
    try:
        with OPENER.open(req, timeout=timeout) as r:
            raw = r.read()
            return r.status, dict(r.headers), json.loads(raw) if raw else None
    except urllib.error.HTTPError as e:
        raw = e.read()
        try:
            parsed = json.loads(raw) if raw else None
        except ValueError:
            parsed = None
        return e.code, dict(e.headers), parsed


class Run:
    """실행 하나. 모든 외부 자원(컨테이너·프로세스·임시 폴더)을 소유하고 [close] 가 지웁니다."""

    def __init__(self, scenario, args):
        self.scenario = scenario
        self.args = args
        self.run_id = f"{scenario}-{datetime.now(timezone.utc).strftime('%Y%m%dT%H%M%SZ')}-{uuid.uuid4().hex[:6]}"
        self.tmp = Path(tempfile.mkdtemp(prefix=f'pro75-{self.run_id}-', dir=args.tmp))
        self.out = EVIDENCE / self.run_id
        self.started = time.monotonic()
        self.pg_port, self.valkey_port = free_port(), free_port()
        self.fake_port, self.app_port = free_port(), free_port()
        self.containers = []
        self.fake = None
        self.app = None
        self.app_starts = 0
        self.workspace_id = tsid()
        self.users = {'admin': tsid(), 'admin2': tsid()}
        self.secrets = set()  # 로그에 있으면 안 되는 값(state·authKey·billingKey·시크릿)
        self.timeline = []
        self.app_args = []

    # ---- 자원 ----
    def mark(self, event, **kv):
        self.timeline.append({'tMs': int((time.monotonic() - self.started) * 1000), 'event': event, **kv})

    def start_infra(self):
        pg = f'pro75h-{self.run_id.lower()}-pg'
        vk = f'pro75h-{self.run_id.lower()}-valkey'
        subprocess.run(['docker', 'run', '-d', '--rm', '--name', pg, '-e', 'POSTGRES_DB=heymoa', '-e',
                        'POSTGRES_USER=heymoa', '-e', 'POSTGRES_PASSWORD=heymoa', '-p',
                        f'127.0.0.1:{self.pg_port}:5432', 'postgres:18.4'], check=True, capture_output=True)
        self.containers.append(pg)
        subprocess.run(['docker', 'run', '-d', '--rm', '--name', vk, '-p', f'127.0.0.1:{self.valkey_port}:6379',
                        'valkey/valkey:9.1'], check=True, capture_output=True)
        self.containers.append(vk)
        self.wait(lambda: subprocess.run(['docker', 'exec', pg, 'pg_isready', '-U', 'heymoa', '-d', 'heymoa'],
                                         capture_output=True).returncode == 0, 60, 'postgres 준비')
        self.pg_container = pg
        self.fake_log = open(self.tmp / 'fake-pg.log', 'ab')
        self.fake = subprocess.Popen(
            [sys.executable, '-I', str(FAKE_PG), '--port', str(self.fake_port), '--db', str(self.tmp / 'fake.sqlite3'),
             '--merchant', f'{FAKE_SECRET}={FAKE_MID}', '--allowed-redirect-prefix', 'http://localhost'],
            stdout=self.fake_log, stderr=subprocess.STDOUT)
        self.wait(lambda: self.fake_admin('GET', '/_admin/health')[0] == 200, 20, 'fake PG 준비')
        self.secrets.add(FAKE_SECRET)

    def start_app(self):
        self.app_starts += 1
        env = dict(os.environ)
        env.update({
            'SPRING_DATASOURCE_URL': f'jdbc:postgresql://localhost:{self.pg_port}/heymoa',
            'REDIS_PORT': str(self.valkey_port),
            'AWS_SQS_LISTENER_ENABLED': 'false',
            'BILLING_FAKE_ENABLED': 'true',
            'BILLING_ENFORCED_WORKSPACE_IDS': self.workspace_id,
            'BILLING_FAKE_BASE_URL': f'http://localhost:{self.fake_port}',
        })
        log = open(self.tmp / f'app-{self.app_starts}.log', 'ab')
        cmd = ['java', '-jar', str(self.jar), f'--server.port={self.app_port}',
               f'--app.api.base-url=http://localhost:{self.app_port}'] + self.app_args
        self.app_cmd = cmd
        self.app = subprocess.Popen(cmd, env=env, stdout=log, stderr=subprocess.STDOUT, cwd=self.tmp)
        log_path = self.tmp / f'app-{self.app_starts}.log'
        self.wait(lambda: 'Started Application' in log_path.read_text(errors='replace') or self.app.poll() is not None,
                  180, '앱 기동')
        if self.app.poll() is not None:
            raise RuntimeError(f'앱이 기동 중 종료됐습니다: exit={self.app.returncode}')
        self.mark('app_started', start=self.app_starts)

    def kill_app(self):
        self.app.send_signal(signal.SIGKILL)
        self.app.wait(10)
        self.mark('app_sigkill', start=self.app_starts)

    def close(self):
        for p in (self.app, self.fake):
            if p and p.poll() is None:
                p.kill()
                p.wait(10)
        for c in self.containers:
            subprocess.run(['docker', 'rm', '-f', c], capture_output=True)

    @staticmethod
    def wait(cond, seconds, what):
        deadline = time.monotonic() + seconds
        while time.monotonic() < deadline:
            try:
                if cond():
                    return
            except Exception:
                pass
            time.sleep(0.2)
        raise TimeoutError(f'{what} 대기 시간 초과({seconds}s)')

    # ---- DB·fake ----
    def sql(self, query):
        r = subprocess.run(['docker', 'exec', '-i', self.pg_container, 'psql', '-U', 'heymoa', '-d', 'heymoa', '-At',
                            '-F', '\t', '-v', 'ON_ERROR_STOP=1', '-c', query], capture_output=True, text=True)
        if r.returncode != 0:
            raise RuntimeError(f'psql 실패: {r.stderr.strip()}')
        return [line.split('\t') for line in r.stdout.splitlines() if line]

    def scalar(self, query):
        rows = self.sql(query)
        return rows[0][0] if rows else None

    def fake_admin(self, method, path, body=None):
        return http(method, f'http://localhost:{self.fake_port}{path}', body)

    def fault(self, **f):
        status, _, resp = self.fake_admin('POST', '/_admin/faults', f)
        assert status == 200, resp
        self.mark('fault_injected', op=f['op'], mode=f['mode'], times=f.get('times', 1))
        return resp

    def ledger(self):
        return self.fake_admin('GET', f'/_admin/ledger?merchantId={FAKE_MID}')[2]

    def seed(self):
        """local-run.md 의 방법: 집행 공간·ADMIN 둘·멤버 행을 psql 로 넣고 HS256 접근 토큰을 쿠키로 씁니다."""
        stmts = []
        for i, uid in enumerate(self.users.values()):
            stmts.append(
                "INSERT INTO users (id, email, name, created_at, updated_at) "
                f"VALUES ('{uid}', 'harness-{i}-{uid.lower()}@example.test', '하네스{i}', now(), now())")
        stmts.append(f"INSERT INTO workspaces (id, name, created_at, updated_at) "
                     f"VALUES ('{self.workspace_id}', '{WORKSPACE_NAME}', now(), now())")
        for uid in self.users.values():
            stmts.append("INSERT INTO workspace_members (id, workspace_id, user_id, role, created_at, updated_at) "
                         f"VALUES ('{tsid()}', '{self.workspace_id}', '{uid}', 'ADMIN', now(), now())")
        self.sql('; '.join(stmts))
        self.cookies = {k: access_token(v) for k, v in self.users.items()}

    # ---- 결제 흐름 ----
    def api(self, method, path, body=None, who='admin'):
        return http(method, f'http://localhost:{self.app_port}{path}', body, self.cookies[who])

    def create_setup(self, request_key=None, who='admin'):
        return self.api('POST', f'/v1/workspaces/{self.workspace_id}/billing/setups', {
            'purpose': 'PURCHASE', 'expectedProductVersion': PRODUCT_VERSION, 'agreementVersion': AGREEMENT_VERSION,
            'requestKey': request_key or str(uuid.uuid4())}, who)

    def authorize(self, created):
        """fake 인증 페이지의 「승인되는 카드」를 고르고 그 302 를 앱 callback 으로 따라갑니다(앱의 303 은 따라가지 않음)."""
        redirect = created['data']['registration']['redirectUrl']
        query = dict(urllib.parse.parse_qsl(urllib.parse.urlsplit(redirect).query))
        self.secrets.update(v for k, v in query.items() if k in ('state',) and v)
        for url in (query.get('successUrl'), query.get('failUrl')):
            for k, v in urllib.parse.parse_qsl(urllib.parse.urlsplit(url or '').query):
                if k == 'state':
                    self.secrets.add(v)
        status, headers, _ = self.fake_admin('GET', '/authorize/choose?' + urllib.parse.urlencode({**query, 'kind': 'approve'}))
        assert status == 302, status
        callback = headers['Location']
        for k, v in urllib.parse.parse_qsl(urllib.parse.urlsplit(callback).query):
            if k == 'authKey':
                self.secrets.add(v)
        status, headers, _ = http('GET', callback)
        assert status == 303, status
        self.mark('card_authorized')

    def complete(self, setup_id, who='admin'):
        return self.api('POST', f'/v1/workspaces/{self.workspace_id}/billing/setups/{setup_id}/complete', None, who)

    def purchase(self):
        status, _, created = self.create_setup()
        assert status == 201, (status, created)
        self.authorize(created)
        status, _, done = self.complete(created['data']['setupId'])
        assert status == 202, (status, done)
        self.mark('complete_accepted')
        return created['data']['setupId']

    def attempt_rows(self):
        return [dict(zip(['id', 'orderId', 'status', 'claimGeneration', 'firstDispatched', 'manualReview', 'errorCode'], r))
                for r in self.sql("SELECT id, order_id, status, claim_generation, first_dispatched_at IS NOT NULL, "
                                  "requires_manual_review, coalesce(error_code, '') FROM billing_payment_attempts ORDER BY created_at")]

    def wait_attempt(self, status, seconds=90):
        seen = []

        def check():
            rows = self.attempt_rows()
            cur = rows[-1]['status'] if rows else None
            if cur and (not seen or seen[-1] != cur):
                seen.append(cur)
                self.mark('attempt_status', status=cur)
            return cur == status
        self.wait(check, seconds, f'attempt {status}')
        return seen

    def db_summary(self):
        q = lambda s: self.sql(s)
        return {
            'setups': [dict(zip(['status', 'failureCode'], r)) for r in q("SELECT status, coalesce(failure_code,'') FROM billing_setups")],
            'cycles': [dict(zip(['status'], r)) for r in q('SELECT status FROM billing_cycles')],
            'attempts': self.attempt_rows(),
            'grants': [dict(zip(['sourceKind', 'status'], r)) for r in q('SELECT source_kind, status FROM billing_entitlement_grants')],
            'refunds': [dict(zip(['origin', 'status', 'claimGeneration', 'manualReview'], r))
                        for r in q('SELECT origin, status, claim_generation, requires_manual_review FROM billing_refunds')],
            'subscription': [dict(zip(['status', 'closedReason', 'chargeGeneration'], r))
                             for r in q("SELECT status, coalesce(closed_reason,''), charge_generation FROM billing_subscriptions")],
            'commands': int(self.scalar('SELECT count(*) FROM billing_commands')),
        }

    def fake_billing_keys(self):
        with sqlite3.connect(self.tmp / 'fake.sqlite3') as c:
            return [r[0] for r in c.execute('SELECT billing_key FROM billing_keys')]

    # ---- 증거 ----
    def write_evidence(self, inputs, expected, actual, checks, first_pass, limits, error=None, reached_target=True):
        self.out.mkdir(parents=True, exist_ok=True)
        self.secrets.update(self.fake_billing_keys())
        app_logs = sorted(self.tmp.glob('app-*.log'))
        text = ''.join(p.read_text(errors='replace') for p in app_logs)
        fake_text = (self.tmp / 'fake-pg.log').read_text(errors='replace')
        leaks = {'app': sum(text.count(s) for s in self.secrets if s), 'fakePg': sum(fake_text.count(s) for s in self.secrets if s)}
        patterns = {'authKeyPrefix': 'fake-auth-', 'stateParam': 'state=', 'secretKey': FAKE_SECRET}
        greps = {name: {'app': text.count(p), 'fakePg': fake_text.count(p)} for name, p in patterns.items()}
        # 비밀값이 로그에 보이면 다른 검사가 다 맞아도 실패다
        checks = checks + [check('로그 비밀값·패턴 0건', sum(leaks.values()) + sum(sum(g.values()) for g in greps.values()), 0)]
        billing = [line for line in text.splitlines() if re.search(r'결제|거래|fake PG|billing', line)]
        mask = lambda line: re.sub('|'.join(re.escape(s) for s in self.secrets if s) or '$^', '****', line)
        (self.out / 'app-billing.log').write_text('\n'.join(mask(l)[:400] for l in billing[-400:]) + '\n')
        (self.out / 'fake-pg.jsonl').write_text('\n'.join(mask(l) for l in fake_text.splitlines()[-300:]) + '\n')
        if error or not all(c['ok'] for c in checks):
            verdict = 'fail'
        elif not reached_target:
            verdict = 'inconclusive'  # 검사는 맞지만 노린 지점을 재현하지 못했다
        else:
            verdict = 'pass'
        manifest = {
            'runId': self.run_id,
            'scenario': self.scenario,
            # 실행 시작 때 고정한 값이다(끝날 때 HEAD 가 아니다). 앱은 jarSha256 의 jar 로 돌았다
            **self.provenance,
            'reachedTarget': reached_target,
            'appCommand': ' '.join(Path(c).name if c.endswith('.jar') else c for c in self.app_cmd),
            'appStarts': self.app_starts,
            'inputs': inputs,
            'expected': expected,
            'actual': actual,
            'checks': checks,
            'verdict': verdict,
            'firstRunPassed': first_pass,
            'error': error,
            'elapsedMs': int((time.monotonic() - self.started) * 1000),
            'timeline': self.timeline,
            'logSecretScan': {'knownSecretValues': len(self.secrets), 'occurrences': leaks, 'patterns': greps},
            'limits': limits,
        }
        (self.out / 'manifest.json').write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + '\n')
        return manifest


def check(name, actual, expected):
    return {'name': name, 'expected': expected, 'actual': actual, 'ok': actual == expected}


def http_and_effects(led):
    return {'httpRequests': led['httpRequests'], 'effects': led['effects'], 'idempotencyReplays': led['idempotencyReplays']}


# A3: fake 가 응답을 내보낸 직후를 노리는 여유
KILL_OFFSET_S = 0.002

COMMON_ARGS = ['--billing.lease=PT8S', '--billing.unknown-recheck=PT2S', '--billing.tick.execute-interval=PT1S',
               '--billing.tick.recover-interval=PT2S']


# ---- 시나리오 ----
def a1(run):
    run.app_args = COMMON_ARGS
    run.start_app()
    run.seed()
    run.fault(op='charge', mode='DROP_RESPONSE_AFTER_EFFECT', match={}, times=1)
    run.purchase()
    seen = run.wait_attempt('SUCCEEDED')
    led, db = run.ledger(), run.db_summary()
    return {
        'inputs': {'faults': [{'op': 'charge', 'mode': 'DROP_RESPONSE_AFTER_EFFECT', 'times': 1}]},
        'expected': {'attemptCount': 1, 'statusPath': ['PROCESSING', 'UNKNOWN', 'SUCCEEDED'], 'approvals': 1,
                     'chargeHttp': 1, 'paidGrants': 1},
        'actual': {'attemptStatusSeen': seen, 'fakePg': http_and_effects(led), 'db': db},
        'checks': [check('attemptCount', len(db['attempts']), 1), check('UNKNOWN 을 거쳤다', 'UNKNOWN' in seen, True),
                   check('approvals', led['effects']['approvals'], 1), check('chargeHttp', led['httpRequests']['charge'], 1),
                   check('paidGrants', sum(g['sourceKind'] == 'PAID' for g in db['grants']), 1),
                   # 화면이 시도 요약의 errorCode 를 「확정 거절 코드」로 읽는다. 성공한 시도에 결과 불명 코드가 남으면 안 된다
                   check('SUCCEEDED 시도의 errorCode', db['attempts'][-1]['errorCode'], '')],
        'limits': ['UNKNOWN 은 DB 폴링(200ms)으로 관측했다. 복구가 그보다 빠르면 놓칠 수 있다',
                   'fake 는 응답 유실을 연결 종료로 만든다(읽기 타임아웃이 아니다)'],
    }


def a2(run, kill_after_effect_delay_ms=None):
    run.app_args = COMMON_ARGS
    run.start_app()
    run.seed()
    if kill_after_effect_delay_ms is None:
        run.fault(op='charge', mode='HOLD_AFTER_EFFECT', match={}, times=1, barrier='b1')
    else:
        run.fault(op='charge', mode='DELAY_AFTER_EFFECT', match={}, times=1, delayMs=kill_after_effect_delay_ms)
    run.purchase()
    if kill_after_effect_delay_ms is None:
        run.wait(lambda: run.fake_admin('GET', '/_admin/barriers')[2]['b1']['waiting'] == 1, 30, 'HOLD 도착')
        run.mark('charge_held_after_effect')
    else:
        run.wait(lambda: run.ledger()['httpRequests']['charge'] == 1, 30, '승인 요청 도착')
        run.mark('charge_arrived')
        # 효과 뒤 delayMs 에 응답이 나간다. 그 직후(응답은 받았고 결과 TX 전)를 노려 죽인다
        time.sleep(kill_after_effect_delay_ms / 1000 + KILL_OFFSET_S)
    run.kill_app()
    # 죽인 뒤에 읽는다 — 읽는 동안(docker exec 수백 ms) 앱이 결과 TX 를 커밋하면 지점을 놓친다. DB 는 죽은 순간의 상태 그대로다
    before = run.attempt_rows()
    if kill_after_effect_delay_ms is None:
        run.fake_admin('POST', '/_admin/barriers/b1/release')
        run.mark('barrier_released')
    run.start_app()
    seen = run.wait_attempt('SUCCEEDED')
    after = run.attempt_rows()
    led, db = run.ledger(), run.db_summary()
    fault = ({'op': 'charge', 'mode': 'HOLD_AFTER_EFFECT', 'barrier': 'b1'} if kill_after_effect_delay_ms is None
             else {'op': 'charge', 'mode': 'DELAY_AFTER_EFFECT', 'delayMs': kill_after_effect_delay_ms})
    same = [(r['id'], r['orderId']) for r in before] == [(r['id'], r['orderId']) for r in after]
    # A3 가 노린 지점은 「PG 응답 수신 뒤·결과 TX 전」이다. 죽은 순간 attempt 가 이미 PROCESSING 을 지났으면 정상 완료 뒤 재기동이라 재현이 아니다
    reached = kill_after_effect_delay_ms is None or (bool(before) and before[-1]['status'] == 'PROCESSING')
    return {
        'reachedTarget': reached,
        'inputs': {'faults': [fault], 'kill': 'SIGKILL 앱 JVM' + (' (PG 응답 대기 중)' if kill_after_effect_delay_ms is None
                                                             else f' (효과 뒤 {kill_after_effect_delay_ms}ms+{int(KILL_OFFSET_S * 1000)}ms)')},
        'expected': {'attemptCount': 1, 'sameAttemptAcrossRestart': True, 'approvals': 1, 'paidGrants': 1},
        'actual': {'beforeKill': before, 'afterRestart': after, 'attemptStatusSeen': seen,
                   'fakePg': http_and_effects(led), 'db': db},
        'checks': [check('attemptCount', len(db['attempts']), 1), check('재기동 전후 attempt id·orderId 동일', same, True),
                   check('approvals', led['effects']['approvals'], 1),
                   check('paidGrants', sum(g['sourceKind'] == 'PAID' for g in db['grants']), 1)],
        'limits': (['재기동 뒤 복구는 리스(8s) 만료 뒤 복구 tick 이 조회로 확정한다'] if kill_after_effect_delay_ms is None else
                   ['종료 지점을 정확히 제어하지 못하는 근사다 — 응답 수신 직후·결과 TX 전에 죽었는지는 보장하지 않는다. '
                    '실제 지점은 beforeKill 의 attempt 상태로만 짐작한다(PROCESSING 이면 결과 TX 전). PROCESSING 이 아니면 '
                    'verdict=inconclusive 다(지점을 놓친 실행은 통과가 아니다)']),
    }


def a3(run):
    return a2(run, kill_after_effect_delay_ms=1500)


def a4(run):
    # 재전송 기한(2s)이 첫 복구(결과 불명 뒤 5s)보다 짧아 복구는 늘 기한 밖이다. 조회 두 번은 500 으로 실패한다
    run.app_args = ['--billing.lease=PT8S', '--billing.unknown-recheck=PT5S', '--billing.tick.execute-interval=PT1S',
                    '--billing.tick.recover-interval=PT2S', '--billing.fake.mutation-retry-window=PT2S']
    run.start_app()
    run.seed()
    run.fault(op='charge', mode='DROP_RESPONSE_AFTER_EFFECT', match={}, times=1)
    run.fault(op='find', mode='FAIL_BEFORE_EFFECT_500', match={}, times=2)
    run.purchase()
    seen = run.wait_attempt('SUCCEEDED', seconds=120)
    led, db = run.ledger(), run.db_summary()
    return {
        'inputs': {'faults': [{'op': 'charge', 'mode': 'DROP_RESPONSE_AFTER_EFFECT', 'times': 1},
                              {'op': 'find', 'mode': 'FAIL_BEFORE_EFFECT_500', 'times': 2}],
                   'config': {'billing.fake.mutation-retry-window': 'PT2S', 'billing.unknown-recheck': 'PT5S'}},
        'expected': {'chargeHttp': 1, 'findHttp': 3, 'approvals': 1, 'final': 'SUCCEEDED'},
        'actual': {'attemptStatusSeen': seen, 'fakePg': http_and_effects(led), 'db': db},
        'checks': [check('chargeHttp(mutation 재전송 0)', led['httpRequests']['charge'], 1),
                   check('findHttp', led['httpRequests']['find'], 3), check('approvals', led['effects']['approvals'], 1),
                   check('final', db['attempts'][-1]['status'], 'SUCCEEDED')],
        'limits': ['재전송 기한을 2초로 줄인 시험 설정이다(운영 TOSS 는 15일에서 여유를 뺀 값)'],
    }


def a5(run):
    run.app_args = COMMON_ARGS
    run.start_app()
    run.seed()
    run.fault(op='charge', mode='HOLD_AFTER_EFFECT', match={}, times=1, barrier='b1')
    run.purchase()
    run.wait(lambda: run.fake_admin('GET', '/_admin/barriers')[2]['b1']['waiting'] == 1, 30, 'HOLD 도착')
    run.mark('charge_held_after_effect')
    status, _, _ = run.api('DELETE', f'/v1/workspaces/{run.workspace_id}/members/me', {'workspaceName': WORKSPACE_NAME})
    assert status == 204, status
    run.mark('payer_left')
    run.fake_admin('POST', '/_admin/barriers/b1/release')
    run.mark('barrier_released')
    run.wait(lambda: run.scalar("SELECT status FROM billing_refunds") == 'SUCCEEDED', 60, '보상 환불 완료')
    run.mark('refund_succeeded')
    led, db = run.ledger(), run.db_summary()
    return {
        'inputs': {'faults': [{'op': 'charge', 'mode': 'HOLD_AFTER_EFFECT', 'barrier': 'b1'}],
                   'action': '응답 대기 중 결제자(ADMIN 2명 중 1명)가 DELETE /v1/workspaces/{id}/members/me'},
        'expected': {'attempt': 'SUCCEEDED', 'grants': 0, 'refund': ['COMPENSATION', 'SUCCEEDED'], 'approvals': 1,
                     'cancels': 1, 'cancelHttp': 1, 'subscription': 'FREE'},
        'actual': {'fakePg': http_and_effects(led), 'db': db},
        'checks': [check('attempt', db['attempts'][-1]['status'], 'SUCCEEDED'), check('grants', len(db['grants']), 0),
                   check('refund', [db['refunds'][0]['origin'], db['refunds'][0]['status']] if db['refunds'] else None,
                         ['COMPENSATION', 'SUCCEEDED']),
                   check('approvals', led['effects']['approvals'], 1), check('cancels', led['effects']['cancels'], 1),
                   check('cancelHttp', led['httpRequests']['cancel'], 1),
                   check('subscription', db['subscription'][0]['status'], 'FREE')],
        'limits': ['fake 어댑터 읽기 타임아웃(10s) 안에 나가기·release 를 끝내야 한다. 넘으면 결과 불명 경로로 간다'],
    }


def b1(run):
    run.app_args = COMMON_ARGS
    run.start_app()
    run.seed()
    key = str(uuid.uuid4())
    creates = parallel(10, lambda: run.create_setup(key))
    created = next(r[2] for r in creates if r[0] == 201)
    setup_id = created['data']['setupId']
    run.mark('creates_done', statuses=sorted(r[0] for r in creates))
    run.authorize(created)
    completes = parallel(10, lambda: run.complete(setup_id))
    run.mark('completes_done', statuses=sorted(r[0] for r in completes))
    run.wait_attempt('SUCCEEDED')
    time.sleep(3)  # 늦은 중복 실행이 없는지 tick 몇 번을 더 본다
    led, db = run.ledger(), run.db_summary()
    create_codes = sorted(r[0] for r in creates)
    return {
        'inputs': {'concurrency': {'createSameRequestKey': 10, 'completeSameSetup': 10}},
        'expected': {'createStatuses': [200] * 9 + [201], 'completeStatuses': [202] * 10, 'setups': 1, 'cycles': 1,
                     'attempts': 1, 'approvals': 1, 'billingKeysIssued': 1},
        'actual': {'createStatuses': create_codes, 'completeStatuses': sorted(r[0] for r in completes),
                   'sameSetupId': len({r[2]['data']['setupId'] for r in creates if r[2] and r[2].get('data')}) == 1,
                   'fakePg': http_and_effects(led), 'db': db},
        'checks': [check('createStatuses', create_codes, [200] * 9 + [201]),
                   check('completeStatuses', sorted(r[0] for r in completes), [202] * 10),
                   check('setups', len(db['setups']), 1), check('cycles', len(db['cycles']), 1),
                   check('attempts', len(db['attempts']), 1), check('approvals', led['effects']['approvals'], 1),
                   check('billingKeysIssued', led['effects']['billingKeysIssued'], 1)],
        'limits': ['동시성은 HTTP 스레드 10개의 시작선을 맞춘 것뿐이다(서버 잠금 대기는 IT 가 따로 본다)'],
    }


def parallel(n, fn):
    gate, results = threading.Barrier(n), [None] * n

    def work(i):
        gate.wait()
        results[i] = fn()
    threads = [threading.Thread(target=work, args=(i,)) for i in range(n)]
    for t in threads:
        t.start()
    for t in threads:
        t.join(60)
    return results


def utc_floor(offset_s=0):
    """초 단위로 자른 지금(UTC) + offset. Kotlin Instant.toString 과 같은 꼴로 쓰려고 초 아래를 버린다."""
    return datetime.fromtimestamp(int(time.time()) + offset_s, timezone.utc)


def iso(dt):
    return dt.strftime('%Y-%m-%dT%H:%M:%SZ')


def create_scan(run, window_start, window_end, page_limit=100):
    """거래 수집 scan 을 psql 로 넣는다. 앱에 scan 을 만드는 외부 진입점이 없어(내부 명령 CreateTransactionScanService 뿐,
    운영자 명령은 APP-1576) 그 서비스가 만드는 것과 같은 행을 만든다. 조회 조건 지문은 TransactionQuery.fingerprint 와 같은 식이다
    (다르면 수집이 QUERY_FINGERPRINT_MISMATCH 로 멈춰 드러난다). fake 는 lookback 이 없어 coverage_start = window_start."""
    ws, we = iso(window_start), iso(window_end)
    fp = hashlib.sha256('|'.join(['FAKE', 'TEST', APP_MID, ws, we, str(page_limit), TRANSACTIONS_CONTRACT]).encode()).hexdigest()
    scan_id = tsid()
    run.sql("INSERT INTO billing_transaction_scans (id, provider, mode, merchant_id, window_start, window_end, coverage_start, "
            "page_limit, request_contract_version, query_fingerprint, page_number, fetched_count, inserted_count, status, "
            "claim_generation, next_attempt_at, created_at, updated_at) "
            f"VALUES ('{scan_id}', 'FAKE', 'TEST', '{APP_MID}', '{ws}', '{we}', '{ws}', {page_limit}, '{TRANSACTIONS_CONTRACT}', "
            f"'{fp}', 0, 0, 0, 'PENDING', 0, now(), now(), now())")
    run.mark('scan_created', windowStart=ws, windowEnd=we)
    return scan_id


def reconciliation_rows(run):
    return {
        'scans': [dict(zip(['status', 'errorCode', 'fetched', 'inserted'], r)) for r in run.sql(
            "SELECT status, coalesce(error_code, ''), fetched_count, inserted_count FROM billing_transaction_scans")],
        'staged': [dict(zip(['remoteStatus', 'status', 'reason', 'applyCode', 'claims'], r)) for r in run.sql(
            "SELECT remote_status, status, coalesce(reason, ''), coalesce(apply_code, ''), claim_generation "
            "FROM billing_remote_transactions ORDER BY occurred_at, remote_record_key")],
    }


def r1(run):
    # 조회 두 번(복구 세대 2·3)이 500 으로 실패하면 세대 3 에서 수동 확인이 서고 다음 조회는 3s×3 뒤다. 그 틈에 대사가 확정해야 한다
    run.app_args = ['--billing.lease=PT8S', '--billing.unknown-recheck=PT3S', '--billing.tick.execute-interval=PT1S',
                    '--billing.tick.recover-interval=PT1S', '--billing.fake.mutation-retry-window=PT1S',
                    '--billing.recovery-claim-limit=3', '--billing.collection.interval=PT1S',
                    '--billing.collection.apply-retry-after=PT1S']
    run.start_app()
    run.seed()
    window_start = utc_floor(-60)
    run.fault(op='charge', mode='DROP_RESPONSE_AFTER_EFFECT', match={}, times=1)
    run.fault(op='find', mode='FAIL_BEFORE_EFFECT_500', match={}, times=2)
    run.purchase()
    run.wait(lambda: (lambda a: bool(a) and a[-1]['manualReview'] == 't')(run.attempt_rows()), 60, '복구 한도 소진(수동 확인)')
    stalled = run.attempt_rows()[-1]
    finds_at_stall = run.ledger()['httpRequests']['find']
    run.mark('recovery_stalled', status=stalled['status'], claimGeneration=stalled['claimGeneration'], findHttp=finds_at_stall)
    # 주입한 조회 장애 두 번은 복구가 다 썼다(장애 해제). 대사를 돌린다
    time.sleep(1.1)
    create_scan(run, window_start, utc_floor())
    seen = run.wait_attempt('SUCCEEDED', seconds=30)
    time.sleep(2)  # 늦은 중복 반영이 없는지 tick 몇 번을 더 본다
    led, db, recon = run.ledger(), run.db_summary(), reconciliation_rows(run)
    approval_rows = [s for s in recon['staged'] if s['reason'] == 'UNKNOWN_APPROVAL']
    by_recon = [s['status'] for s in approval_rows] == ['APPLIED'] and approval_rows[0]['applyCode'] == 'EFFECT_APPLIED'
    reached = stalled['status'] == 'UNKNOWN' and finds_at_stall == 2 and by_recon
    return {
        'reachedTarget': reached,
        'inputs': {'faults': [{'op': 'charge', 'mode': 'DROP_RESPONSE_AFTER_EFFECT', 'times': 1},
                              {'op': 'find', 'mode': 'FAIL_BEFORE_EFFECT_500', 'times': 2}],
                   'config': {'billing.recovery-claim-limit': 3, 'billing.unknown-recheck': 'PT3S',
                              'billing.fake.mutation-retry-window': 'PT1S'},
                   'reconciliation': 'scan 행을 psql 로 넣음(외부 진입점 없음)'},
        'expected': {'chargeHttp': 1, 'approvals': 1, 'paidGrants': 1, 'final': 'SUCCEEDED',
                     'confirmedBy': 'reconciliation(APPLIED/EFFECT_APPLIED)'},
        'actual': {'atStall': stalled, 'findHttpAtStall': finds_at_stall, 'attemptStatusSeen': seen,
                   'fakePg': http_and_effects(led), 'db': db, 'reconciliation': recon},
        'checks': [check('chargeHttp(승인 재전송 0)', led['httpRequests']['charge'], 1),
                   check('approvals', led['effects']['approvals'], 1),
                   check('paidGrants', sum(g['sourceKind'] == 'PAID' for g in db['grants']), 1),
                   check('final', db['attempts'][-1]['status'], 'SUCCEEDED'),
                   check('attemptCount', len(db['attempts']), 1)],
        'limits': ['일반 복구는 수동 확인을 세운 뒤에도 backoff(unknown-recheck × 세대) 로 조회를 계속한다. 「복구가 멈춘 상태」는 '
                   '수동 확인 표시와 다음 조회까지의 틈(9s)으로 근사했다. 대사가 확정하지 못하고 복구가 먼저 확정하면 '
                   'applyCode=ALREADY_SETTLED 가 되고 verdict=inconclusive 다',
                   'scan 은 운영자 명령(APP-1576) 대신 psql 로 넣었다'],
    }


def r2(run):
    run.app_args = COMMON_ARGS + ['--billing.collection.interval=PT1S']
    run.start_app()
    run.seed()
    window_start = utc_floor(-60)
    run.purchase()
    run.wait_attempt('SUCCEEDED')
    payment_key = run.scalar('SELECT payment_key FROM billing_payment_attempts')
    status, _, _ = run.fake_admin('POST', '/_admin/external-cancel',
                                  {'merchantId': FAKE_MID, 'paymentKey': payment_key, 'reason': 'merchant-console'})
    assert status == 200, status
    run.mark('external_cancel')
    time.sleep(1.1)
    create_scan(run, window_start, utc_floor())
    run.wait(lambda: run.scalar('SELECT status FROM billing_subscriptions') == 'ENDED', 30, '구독 종료')
    run.mark('subscription_ended')
    time.sleep(2)
    led, db, recon = run.ledger(), run.db_summary(), reconciliation_rows(run)
    cancel_rows = [s for s in recon['staged'] if s['remoteStatus'] == 'CANCELED']
    return {
        'inputs': {'action': 'fake PG /_admin/external-cancel 로 우리 서버를 거치지 않은 전액 취소',
                   'reconciliation': 'scan 행을 psql 로 넣음(외부 진입점 없음)'},
        'expected': {'cancelHttpFromServer': 0, 'cancels': 1, 'activePaidGrants': 0, 'subscription': ['ENDED', 'REFUNDED'],
                     'refunds': [['RECONCILIATION', 'SUCCEEDED']]},
        'actual': {'fakePg': http_and_effects(led), 'db': db, 'reconciliation': recon},
        'checks': [check('cancelHttp(우리 서버가 보낸 취소)', led['httpRequests']['cancel'], 0),
                   check('cancels', led['effects']['cancels'], 1),
                   check('activePaidGrants', sum(g['sourceKind'] == 'PAID' and g['status'] == 'ACTIVE' for g in db['grants']), 0),
                   check('subscription', [db['subscription'][0]['status'], db['subscription'][0]['closedReason']],
                         ['ENDED', 'REFUNDED']),
                   check('refunds', [[r['origin'], r['status']] for r in db['refunds']], [['RECONCILIATION', 'SUCCEEDED']]),
                   check('취소 행 적용', [[s['status'], s['applyCode']] for s in cancel_rows], [['APPLIED', 'EFFECT_APPLIED']])],
        'limits': ['scan 은 운영자 명령(APP-1576) 대신 psql 로 넣었다',
                   '외부 취소는 fake 관리 경로가 만든다(토스 상점 화면 취소를 증명하지 않는다)'],
    }


RUNNERS = {'A1': a1, 'A2': a2, 'A3': a3, 'A4': a4, 'A5': a5, 'B1': b1, 'R1': r1, 'R2': r2}


def run_one(name, args, jar, provenance):
    run = Run(name, args)
    run.jar = jar
    run.provenance = provenance
    run.app_cmd = []
    result, error = None, None
    try:
        run.start_infra()
        result = RUNNERS[name](run)
    except Exception as e:  # 실패도 증거로 남긴다
        error = f'{type(e).__name__}: {e}'
        traceback.print_exc()
    try:
        r = result or {'inputs': {}, 'expected': {}, 'actual': {}, 'checks': [], 'limits': []}
        if error and not result:
            try:
                r['actual'] = {'db': run.db_summary(), 'fakePg': http_and_effects(run.ledger())}
            except Exception:
                pass
        manifest = run.write_evidence(r['inputs'], r['expected'], r['actual'], r['checks'], args.first_run,
                                      r['limits'], error, r.get('reachedTarget', True))
        print(json.dumps({'runId': run.run_id, 'verdict': manifest['verdict'], 'elapsedMs': manifest['elapsedMs']},
                         ensure_ascii=False), flush=True)
        return manifest['verdict']
    finally:
        run.close()
        if not args.keep_tmp:
            shutil.rmtree(run.tmp, ignore_errors=True)


def main():
    ap = argparse.ArgumentParser(description='PRO-75 결제 결과 불명 복구 하네스')
    ap.add_argument('scenarios', nargs='+', help=f"{', '.join(SCENARIOS)} 또는 all")
    ap.add_argument('--skip-build', action='store_true', help='./gradlew bootJar 를 건너뛴다(이미 만든 jar)')
    ap.add_argument('--keep-tmp', action='store_true', help='원본 로그·sqlite 를 남긴다(커밋하지 않는 임시 폴더)')
    ap.add_argument('--tmp', default=None, help='임시 폴더 위치(기본 시스템 임시 폴더)')
    ap.add_argument('--first-run', default=None, choices=['yes', 'no'],
                    help='이 시나리오가 처음부터 통과했는지 manifest 에 적는다(사람이 판정)')
    args = ap.parse_args()
    names = SCENARIOS if args.scenarios == ['all'] else args.scenarios
    git = lambda *a: subprocess.run(['git', *a], cwd=REPO, capture_output=True, text=True).stdout.strip()
    # 빌드 전에 고정한다. --skip-build 면 jar 가 이 SHA 에서 만들어졌다는 보장이 없어 skipBuild 로 남긴다
    provenance = {
        'codeSha': git('rev-parse', 'HEAD'),
        'workingTreeDirty': bool(git('status', '--porcelain')),
        'argv': [Path(sys.executable).name, *sys.orig_argv[1:]] if hasattr(sys, 'orig_argv') else sys.argv,
        'skipBuild': args.skip_build,
    }
    if not args.skip_build:
        subprocess.run(['./gradlew', 'bootJar', '-q'], cwd=REPO, check=True)
    # 실행 중 다른 빌드가 jar 를 바꾸지 않게 복사본으로 돈다
    jar_dir = Path(tempfile.mkdtemp(prefix='pro75-jar-', dir=args.tmp))
    jar = jar_dir / JAR.name
    shutil.copy2(JAR, jar)
    provenance['jarSha256'] = hashlib.sha256(jar.read_bytes()).hexdigest()
    try:
        verdicts = {n: run_one(n, args, jar, provenance) for n in names}
    finally:
        shutil.rmtree(jar_dir, ignore_errors=True)
    print(json.dumps(verdicts), flush=True)
    sys.exit(0 if all(v == 'pass' for v in verdicts.values()) else 1)


if __name__ == '__main__':
    main()
