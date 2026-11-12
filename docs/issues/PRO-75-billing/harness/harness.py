#!/usr/bin/env python3
"""결제 「결과 불명 복구」·거래 대사·카드 등록 재현 하네스 (PRO-75, APP-1557·APP-1561·APP-1585). Python 3 표준 라이브러리만 씁니다.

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
from datetime import datetime, timedelta, timezone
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
KST = timezone(timedelta(hours=9))
SCENARIOS = ['A1', 'A2', 'A3', 'A4', 'A5', 'B1', 'R1', 'R2', 'G1', 'G2', 'C1', 'K1', 'K2']
# 앱이 스스로 거래를 수집하게 하는 짧은 간격(운영 기본은 하루, 첫 회 5분 뒤). 분류·적용 tick 도 짧게 둔다
COLLECT_ARGS = ['--billing.collection.interval=PT1S', '--billing.collection.initial-delay=PT1S',
                '--billing.collection.apply-interval=PT1S']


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


def form_page(url):
    """fake 결제창이 돌려준 자동 제출 폼에서 (상태, action, 값) 을 읽습니다."""
    with OPENER.open(urllib.request.Request(url), timeout=30) as r:
        page = r.read().decode()
        action = re.search(r'action="([^"]*)"', page)
        fields = dict(re.findall(r'name="([^"]*)" value="([^"]*)"', page))
        unescape = __import__('html').unescape
        return r.status, unescape(action.group(1)) if action else None, {k: unescape(v) for k, v in fields.items()}


def post_form(url, fields):
    """브라우저처럼 폼을 POST 합니다(페이플은 결과를 PCD_RST_URL 로 POST 한다). 상태 코드를 돌려줍니다."""
    req = urllib.request.Request(url, data=urllib.parse.urlencode(fields).encode(), method='POST')
    req.add_header('Content-Type', 'application/x-www-form-urlencoded')
    try:
        with OPENER.open(req, timeout=30) as r:
            return r.status
    except urllib.error.HTTPError as e:
        return e.code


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
        self.other_workspace_id = tsid()  # K2 의 두 번째 공간(같은 카드를 등록한다)
        self.users = {'admin': tsid(), 'admin2': tsid()}
        self.secrets = set()  # 로그에 있으면 안 되는 값(state·billingKey·시크릿)
        self.timeline = []
        self.app_args = []
        self.fake_args = []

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
        self.start_fake()
        self.secrets.add(FAKE_SECRET)

    def start_fake(self):
        """같은 포트·같은 sqlite 로 띄운다. 멈췄다 다시 띄워도 장부(승인·요청 수)는 남고 장애 목록·시계는 사라진다."""
        self.fake = subprocess.Popen(
            [sys.executable, '-I', str(FAKE_PG), '--port', str(self.fake_port), '--db', str(self.tmp / 'fake.sqlite3'),
             '--merchant', f'{FAKE_SECRET}={FAKE_MID}', '--allowed-redirect-prefix', 'http://localhost'] + self.fake_args,
            stdout=self.fake_log, stderr=subprocess.STDOUT)
        self.wait(lambda: self.fake_admin('GET', '/_admin/health')[0] == 200, 20, 'fake PG 준비')
        self.mark('fake_pg_started')

    def stop_fake(self):
        """프로세스를 죽여 포트에 아무도 듣지 않게 한다 — 앱의 연결이 거부된다(요청이 PG 에 닿지 않는다)."""
        self.fake.kill()
        self.fake.wait(10)
        self.mark('fake_pg_stopped')

    def app_log_count(self, needle):
        return sum(p.read_text(errors='replace').count(needle) for p in sorted(self.tmp.glob('app-*.log')))

    def start_app(self):
        self.app_starts += 1
        env = dict(os.environ)
        env.update({
            'SPRING_DATASOURCE_URL': f'jdbc:postgresql://localhost:{self.pg_port}/heymoa',
            'REDIS_PORT': str(self.valkey_port),
            'AWS_SQS_LISTENER_ENABLED': 'false',
            'BILLING_FAKE_ENABLED': 'true',
            'BILLING_ENFORCED_WORKSPACE_IDS': f'{self.workspace_id},{self.other_workspace_id}',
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
        for ws in (self.workspace_id, self.other_workspace_id):
            stmts.append(f"INSERT INTO workspaces (id, name, created_at, updated_at) "
                         f"VALUES ('{ws}', '{WORKSPACE_NAME}', now(), now())")
            for uid in self.users.values():
                stmts.append("INSERT INTO workspace_members (id, workspace_id, user_id, role, created_at, updated_at) "
                             f"VALUES ('{tsid()}', '{ws}', '{uid}', 'ADMIN', now(), now())")
        self.sql('; '.join(stmts))
        self.cookies = {k: access_token(v) for k, v in self.users.items()}

    # ---- 결제 흐름 ----
    def api(self, method, path, body=None, who='admin'):
        return http(method, f'http://localhost:{self.app_port}{path}', body, self.cookies[who])

    def create_setup(self, request_key=None, who='admin', workspace_id=None):
        return self.api('POST', f'/v1/workspaces/{workspace_id or self.workspace_id}/billing/setups', {
            'purpose': 'PURCHASE', 'expectedProductVersion': PRODUCT_VERSION, 'agreementVersion': AGREEMENT_VERSION,
            'requestKey': request_key or str(uuid.uuid4())}, who)

    def authorize(self, created, kind='approve', card=None):
        """fake 결제창에서 카드를 고르고, 결제창이 돌려준 POST 폼(빌링키를 실은 복귀)을 앱 callback 으로 보냅니다(앱의 303 은 따라가지
        않음). [card] 가 같으면 같은 카드라 fake 가 같은 빌링키를 준다."""
        redirect = created['data']['registration']['redirectUrl']
        query = dict(urllib.parse.parse_qsl(urllib.parse.urlsplit(redirect).query))
        self.secrets.update(v for k, v in query.items() if k in ('state',) and v)
        for url in (query.get('successUrl'), query.get('failUrl')):
            for k, v in urllib.parse.parse_qsl(urllib.parse.urlsplit(url or '').query):
                if k == 'state':
                    self.secrets.add(v)
        choose = {**query, 'kind': kind, **({'card': card} if card else {})}
        status, action, fields = form_page(f'http://localhost:{self.fake_port}/authorize/choose?' + urllib.parse.urlencode(choose))
        assert status == 200 and action, status
        if fields.get('billingKey'):
            self.secrets.add(fields['billingKey'])
        status = post_form(action, fields)
        assert status == 303, status
        self.mark('card_authorized', kind=kind)

    def complete(self, setup_id, who='admin', workspace_id=None):
        return self.api('POST', f'/v1/workspaces/{workspace_id or self.workspace_id}/billing/setups/{setup_id}/complete',
                        None, who)

    def purchase(self, kind='approve', card=None, workspace_id=None):
        status, _, created = self.create_setup(workspace_id=workspace_id)
        assert status == 201, (status, created)
        self.authorize(created, kind, card)
        status, _, done = self.complete(created['data']['setupId'], workspace_id=workspace_id)
        assert status == 202, (status, done)
        self.mark('complete_accepted')
        return created['data']['setupId']

    def attempt_rows(self):
        return [dict(zip(['id', 'orderId', 'status', 'claimGeneration', 'firstDispatched', 'manualReview', 'errorCode'], r))
                for r in self.sql("SELECT id, order_id, status, claim_generation, first_dispatched_at IS NOT NULL, "
                                  "requires_manual_review, coalesce(error_code, '') FROM billing_payment_attempts ORDER BY created_at")]

    def attempt_dates(self):
        """마지막 시도의 첫 전송·PG 승인 시각을 한국 날짜(YYYYMMDD)로."""
        rows = self.sql("SELECT to_char(first_dispatched_at AT TIME ZONE 'Asia/Seoul', 'YYYYMMDD'), "
                        "coalesce(to_char(approved_at AT TIME ZONE 'Asia/Seoul', 'YYYYMMDD'), '') "
                        'FROM billing_payment_attempts ORDER BY created_at')
        return dict(zip(['dispatchedOn', 'approvedOn'], rows[-1])) if rows else {}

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
        patterns = {'billingKeyPrefix': 'bk_', 'stateParam': 'state=', 'secretKey': FAKE_SECRET}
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
    return {'httpRequests': led['httpRequests'], 'effects': led['effects']}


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


def a2(run):
    run.app_args = COMMON_ARGS
    run.start_app()
    run.seed()
    run.fault(op='charge', mode='HOLD_AFTER_EFFECT', match={}, times=1, barrier='b1')
    run.purchase()
    run.wait(lambda: run.fake_admin('GET', '/_admin/barriers')[2]['b1']['waiting'] == 1, 30, 'HOLD 도착')
    run.mark('charge_held_after_effect')
    run.kill_app()
    before = run.attempt_rows()
    run.fake_admin('POST', '/_admin/barriers/b1/release')
    run.mark('barrier_released')
    run.start_app()
    seen = run.wait_attempt('SUCCEEDED')
    after = run.attempt_rows()
    led, db = run.ledger(), run.db_summary()
    same = [(r['id'], r['orderId']) for r in before] == [(r['id'], r['orderId']) for r in after]
    return {
        'inputs': {'faults': [{'op': 'charge', 'mode': 'HOLD_AFTER_EFFECT', 'barrier': 'b1'}],
                   'kill': 'SIGKILL 앱 JVM (PG 응답 대기 중)'},
        'expected': {'attemptCount': 1, 'sameAttemptAcrossRestart': True, 'approvals': 1, 'chargeHttp': 1, 'paidGrants': 1},
        'actual': {'beforeKill': before, 'afterRestart': after, 'attemptStatusSeen': seen,
                   'fakePg': http_and_effects(led), 'db': db},
        'checks': [check('attemptCount', len(db['attempts']), 1), check('재기동 전후 attempt id·orderId 동일', same, True),
                   check('approvals', led['effects']['approvals'], 1),
                   check('chargeHttp(시도당 1, 재전송 0)', led['httpRequests']['charge'], 1),
                   check('paidGrants', sum(g['sourceKind'] == 'PAID' for g in db['grants']), 1)],
        'limits': ['재기동 뒤 복구는 리스(8s) 만료 뒤 복구 tick 이 조회로만 확정한다(승인을 다시 보내지 않는다)'],
    }


LOCK_APP_NAME = 'pro75-harness-lock'


def a3(run):
    """결과 TX 직전 종료. 결과 반영은 root(구독) 행을 가장 먼저 잠근다(ApplyChargeResultHandler: root → cycle → attempt).
    하네스가 그 행을 먼저 잡아 두면 앱은 PG 응답을 받은 뒤 그 잠금에서 기다린다 — 기다리는 것을 확인하고 죽인다."""
    run.app_args = COMMON_ARGS
    run.start_app()
    run.seed()
    run.fault(op='charge', mode='HOLD_AFTER_EFFECT', match={}, times=1, barrier='b1')
    run.purchase()
    run.wait(lambda: run.fake_admin('GET', '/_admin/barriers')[2]['b1']['waiting'] == 1, 30, 'HOLD 도착')
    run.mark('charge_held_after_effect')
    lock_sql = f"SELECT id FROM billing_subscriptions WHERE workspace_id = '{run.workspace_id}' FOR UPDATE"
    locker = subprocess.Popen(['docker', 'exec', '-i', run.pg_container, 'psql', '-U', 'heymoa', '-d', 'heymoa', '-At',
                               '-v', 'ON_ERROR_STOP=1'], stdin=subprocess.PIPE, stdout=subprocess.DEVNULL,
                              stderr=subprocess.DEVNULL, text=True)
    try:
        locker.stdin.write(f"SET application_name = '{LOCK_APP_NAME}';\nBEGIN;\n{lock_sql};\n")
        locker.stdin.flush()
        run.wait(lambda: run.scalar(f"SELECT count(*) FROM pg_stat_activity WHERE application_name = '{LOCK_APP_NAME}' "
                                    "AND state = 'idle in transaction' AND query ILIKE '%FOR UPDATE%'") == '1',
                 10, '하네스 root 잠금')
        run.mark('root_locked_by_harness')
        # 잠금 전에 시도가 이미 결과를 가졌으면(그럴 수 없지만) 지점이 아니다
        at_lock = run.attempt_rows()[-1]['status']
        run.fake_admin('POST', '/_admin/barriers/b1/release')
        run.mark('barrier_released')
        waiter_q = ("SELECT a.pid, a.wait_event_type, substring(lower(a.query) from '\\sfrom\\s+(\\w+)'), "
                    "a.query ~* 'for\\s+(no key\\s+)?update' "
                    "FROM pg_stat_activity a WHERE a.application_name <> '" + LOCK_APP_NAME + "' AND "
                    "(SELECT pid FROM pg_stat_activity WHERE application_name = '" + LOCK_APP_NAME + "') = ANY(pg_blocking_pids(a.pid))")
        waiters = []
        # fake 어댑터 읽기 타임아웃(10s) 안에 응답이 나갔으니, 그 응답을 받은 결과 TX 가 곧 잠금에 줄 선다
        run.wait(lambda: bool(waiters.extend(run.sql(waiter_q)) or waiters), 8, '결과 TX 의 잠금 대기')
        waiter = [dict(zip(['pid', 'waitEventType', 'table', 'forUpdate'], w)) for w in waiters]
        run.mark('result_tx_waiting_on_root', waiters=len(waiter))
        run.kill_app()
        before = run.attempt_rows()
        locker.stdin.write('COMMIT;\n\\q\n')
        locker.stdin.close()
        locker.wait(10)
        run.mark('harness_lock_released')
    finally:
        if locker.poll() is None:
            locker.kill()
    # 죽은 앱의 백엔드는 잠금을 얻은 뒤 클라이언트가 없어 커밋하지 못하고 끝난다. 풀고 나서도 PROCESSING 이어야 한다
    time.sleep(1)
    after_unlock = run.attempt_rows()
    run.start_app()
    seen = run.wait_attempt('SUCCEEDED')
    after = run.attempt_rows()
    led, db = run.ledger(), run.db_summary()
    same = [(r['id'], r['orderId']) for r in before] == [(r['id'], r['orderId']) for r in after]
    blocked_on_root = any(w['waitEventType'] == 'Lock' and w['table'] == 'billing_subscriptions' and w['forUpdate'] == 't'
                          for w in waiter)
    reached = (at_lock == 'PROCESSING' and blocked_on_root and bool(before) and before[-1]['status'] == 'PROCESSING'
               and after_unlock[-1]['status'] == 'PROCESSING')
    return {
        'reachedTarget': reached,
        'inputs': {'faults': [{'op': 'charge', 'mode': 'HOLD_AFTER_EFFECT', 'barrier': 'b1'}],
                   'lock': f'HOLD 중 별도 psql 세션(application_name={LOCK_APP_NAME})에서 BEGIN; {lock_sql} → HOLD 풂 → '
                           '앱 결과 TX 가 그 잠금에서 기다리는 것을 pg_blocking_pids 로 확인 → SIGKILL → COMMIT 으로 잠금 풂 → 재기동',
                   'kill': 'SIGKILL 앱 JVM (PG 응답 수신 뒤, 결과 TX 가 root 잠금 대기 중)'},
        'expected': {'attemptCount': 1, 'sameAttemptAcrossRestart': True, 'approvals': 1, 'paidGrants': 1,
                     'atKill': 'PROCESSING', 'resultTxBlockedOnRoot': True},
        'actual': {'attemptAtLock': at_lock, 'lockWaiters': waiter, 'beforeKill': before, 'afterUnlock': after_unlock,
                   'afterRestart': after, 'attemptStatusSeen': seen, 'fakePg': http_and_effects(led), 'db': db},
        'checks': [check('attemptCount', len(db['attempts']), 1), check('재기동 전후 attempt id·orderId 동일', same, True),
                   check('approvals', led['effects']['approvals'], 1), check('chargeHttp', led['httpRequests']['charge'], 1),
                   check('paidGrants', sum(g['sourceKind'] == 'PAID' for g in db['grants']), 1)],
        'limits': ['reachedTarget 근거: 잠금 직전 시도 PROCESSING, 잠금 대기자 중 billing_subscriptions 를 잠그려는 Lock 대기가 있음, '
                   '죽인 순간과 잠금을 푼 뒤에도 PROCESSING. 대기자가 결과 TX 라는 것은 쿼리 모양(구독 FOR UPDATE)과 시점(HOLD 를 푼 직후)으로 '
                   '짐작한다 — 같은 행을 잠그는 다른 tick 이 그 순간 줄 섰을 가능성은 배제하지 않았다',
                   '하네스 잠금이 앱의 다른 작업(복구·갱신 tick)도 막을 수 있다. 앱에는 잠금 대기 시간 제한이 없다'],
    }


def a4(run):
    """자정 경계. 응답을 잃은 승인이 PG 에는 전송 다음 날짜(KST)로 잡혀 있다. 조회는 전송 날짜에서 못 찾고 다음 날에서 찾는다.
    fake 의 시계(/_admin/clock)를 다음 한국 자정 직후로 옮겨 승인 시각을 내일로 만든다. 앱 시계는 그대로라 전송은 오늘이다."""
    run.app_args = COMMON_ARGS
    run.start_app()
    run.seed()
    now = datetime.now(timezone.utc)
    kst_now = now.astimezone(KST)
    next_midnight = (kst_now + timedelta(days=1)).replace(hour=0, minute=0, second=1, microsecond=0)
    offset = (next_midnight - kst_now).total_seconds()
    status, _, _ = run.fake_admin('POST', '/_admin/clock', {'offsetSeconds': offset})
    assert status == 200, status
    run.mark('fake_clock_moved_past_midnight', offsetSeconds=int(offset))
    run.fault(op='charge', mode='DROP_RESPONSE_AFTER_EFFECT', match={}, times=1)
    run.purchase()
    seen = run.wait_attempt('SUCCEEDED')
    led, db, dates = run.ledger(), run.db_summary(), run.attempt_dates()
    reached = bool(dates) and dates['dispatchedOn'] != dates['approvedOn'] and 'UNKNOWN' in seen
    return {
        'reachedTarget': reached,
        'inputs': {'faults': [{'op': 'charge', 'mode': 'DROP_RESPONSE_AFTER_EFFECT', 'times': 1}],
                   'fakeClock': f'POST /_admin/clock offsetSeconds={int(offset)} (다음 한국 자정 + 1초)'},
        'expected': {'chargeHttp': 1, 'findHttp': 2, 'approvals': 1, 'final': 'SUCCEEDED', 'paidGrants': 1,
                     'approvedOn': 'dispatchedOn + 1일'},
        'actual': {'attemptStatusSeen': seen, 'dates': dates, 'fakePg': http_and_effects(led), 'db': db},
        'checks': [check('chargeHttp(시도당 1, 재전송 0)', led['httpRequests']['charge'], 1),
                   check('findHttp(전송 날짜 못 찾음 + 다음 날 찾음)', led['httpRequests']['find'], 2),
                   check('approvals', led['effects']['approvals'], 1),
                   check('final', db['attempts'][-1]['status'], 'SUCCEEDED'),
                   check('paidGrants', sum(g['sourceKind'] == 'PAID' for g in db['grants']), 1)],
        'limits': ['fake 의 시계만 옮겨 승인 날짜를 내일로 만든다. 승인 시각이 앱 시계보다 최대 하루 앞서 첫 기간도 그만큼 앞선다',
                   '한국 자정 직전(1초 안)에 돌리면 전송도 내일이 되어 지점에 닿지 못한다(reachedTarget=false → inconclusive)'],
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
                   check('chargeHttp(시도당 1)', led['httpRequests']['charge'], 1),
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
                     'attempts': 1, 'approvals': 1, 'billingKeys': 1, 'verifyHttp': 1},
        'actual': {'createStatuses': create_codes, 'completeStatuses': sorted(r[0] for r in completes),
                   'sameSetupId': len({r[2]['data']['setupId'] for r in creates if r[2] and r[2].get('data')}) == 1,
                   'fakePg': http_and_effects(led), 'db': db},
        'checks': [check('createStatuses', create_codes, [200] * 9 + [201]),
                   check('completeStatuses', sorted(r[0] for r in completes), [202] * 10),
                   check('setups', len(db['setups']), 1), check('cycles', len(db['cycles']), 1),
                   check('attempts', len(db['attempts']), 1), check('approvals', led['effects']['approvals'], 1),
                   check('chargeHttp(시도당 1)', led['httpRequests']['charge'], 1),
                   check('billingKeys', led['effects']['billingKeys'], 1),
                   check('verifyHttp(등록 확인 조회)', led['httpRequests']['verify'], 1)],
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


def reconciliation_rows(run):
    return {
        'staged': [dict(zip(['remoteStatus', 'status', 'reason', 'applyCode', 'claims'], r)) for r in run.sql(
            "SELECT remote_status, status, coalesce(reason, ''), coalesce(apply_code, ''), claim_generation "
            "FROM billing_remote_transactions ORDER BY occurred_at, remote_record_key")],
        'days': [dict(zip(['day', 'read'], r)) for r in run.sql(
            "SELECT day, read_at IS NOT NULL FROM billing_transaction_collection_days ORDER BY day")],
    }


# 수집은 닫힌 날(어제부터, KST)만 읽는다. 하루를 기다릴 수 없어 그 주문의 목록 거래를 어제 정오(KST)로 옮긴다(fake /_admin/backdate).
# fake 시계(A4 방식)를 옮기지 않는 까닭: 승인 시각이 어제가 되면 결제일자도 어제가 되는데, 승인 조회는 전송 날짜(앱 시계 = 오늘)와 다음 날을
# 보므로 대사의 단건 조회가 못 찾는다. backdate 는 목록 날짜만 옮기고 결제일자(조회·취소의 열쇠)는 그대로 둔다
def yesterday_noon_kst():
    day = (datetime.now(KST) - timedelta(days=1)).date()
    return datetime(day.year, day.month, day.day, 12, tzinfo=KST), day.isoformat()


def backdate_order_to_yesterday(run, order_id):
    at, day = yesterday_noon_kst()
    status, _, resp = run.fake_admin('POST', '/_admin/backdate',
                                     {'merchantId': FAKE_MID, 'orderId': order_id, 'transactionAt': at.isoformat()})
    assert status == 200, resp
    run.mark('transactions_backdated', day=day)
    return day


def listed_dates(run):
    """fake 가 받은 거래 목록 요청의 날짜(YYYYMMDD) 집합."""
    dates = set()
    for line in (run.tmp / 'fake-pg.log').read_text(errors='replace').splitlines():
        try:
            rec = json.loads(line)
        except ValueError:
            continue
        if rec.get('op') == 'transactions' and rec.get('date'):
            dates.add(rec['date'])
    return dates


def today_kst():
    return datetime.now(KST).strftime('%Y%m%d')


def r1(run):
    # 조회 두 번(복구 세대 2·3)이 500 으로 실패하면 세대 3 에서 수동 확인이 서고 다음 조회는 3s×3 뒤다. 그 틈에 대사가 확정해야 한다.
    # 조회 한 번은 전송 날짜와 다음 날짜를 본다(전송 날짜가 불명이면 다음 날짜도 본다) — 복구 한 번에 find HTTP 2 라 조회 장애는 4 번 넣는다
    run.app_args = ['--billing.lease=PT8S', '--billing.unknown-recheck=PT3S', '--billing.tick.execute-interval=PT1S',
                    '--billing.tick.recover-interval=PT1S',
                    '--billing.recovery-claim-limit=3', '--billing.collection.apply-retry-after=PT1S'] + COLLECT_ARGS
    run.start_app()
    run.seed()
    # 앱이 1초마다 스스로 수집한다(어제부터 사흘). 복구가 멈추기(수동 확인) 전에 대사가 먼저 확정하면 이 시나리오가 보려는 「복구가 못 한 것을
    # 대사가 한다」가 아니게 되므로, 그때까지 fake 의 거래 목록을 500 으로 막는다. 수집은 날마다 「덜 읽음」을 내고 다음 회차에 다시 읽는다
    run.fault(op='transactions', mode='FAIL_BEFORE_EFFECT_500', match={}, times=100000)
    run.fault(op='charge', mode='DROP_RESPONSE_AFTER_EFFECT', match={}, times=1)
    run.fault(op='find', mode='FAIL_BEFORE_EFFECT_500', match={}, times=4)
    run.purchase()
    run.wait(lambda: (lambda a: bool(a) and a[-1]['manualReview'] == 't')(run.attempt_rows()), 60, '복구 한도 소진(수동 확인)')
    stalled = run.attempt_rows()[-1]
    finds_at_stall = run.ledger()['httpRequests']['find']
    run.mark('recovery_stalled', status=stalled['status'], claimGeneration=stalled['claimGeneration'], findHttp=finds_at_stall)
    incomplete_at_stall = run.app_log_count('거래 수집 덜 읽음')
    day = backdate_order_to_yesterday(run, run.scalar('SELECT order_id FROM billing_payment_attempts'))
    # 주입한 조회 장애 네 번(복구 두 번 × 두 날짜)은 복구가 다 썼다. 남은 것은 거래 목록 장애뿐이라 모두 풀면 다음 수집 회차가 읽는다
    status, _, _ = run.fake_admin('DELETE', '/_admin/faults')
    assert status == 200, status
    run.mark('transactions_fault_cleared')
    seen = run.wait_attempt('SUCCEEDED', seconds=30)
    time.sleep(2)  # 늦은 중복 반영이 없는지 tick 몇 번을 더 본다
    led, db, recon = run.ledger(), run.db_summary(), reconciliation_rows(run)
    approval_rows = [s for s in recon['staged'] if s['reason'] == 'UNKNOWN_APPROVAL']
    by_recon = [s['status'] for s in approval_rows] == ['APPLIED'] and approval_rows[0]['applyCode'] == 'EFFECT_APPLIED'
    reached = stalled['status'] == 'UNKNOWN' and finds_at_stall == 4 and by_recon
    return {
        'reachedTarget': reached,
        'inputs': {'faults': [{'op': 'charge', 'mode': 'DROP_RESPONSE_AFTER_EFFECT', 'times': 1},
                              {'op': 'find', 'mode': 'FAIL_BEFORE_EFFECT_500', 'times': 4}],
                   'config': {'billing.recovery-claim-limit': 3, 'billing.unknown-recheck': 'PT3S'},
                   'reconciliation': '앱이 스스로 수집(billing.collection.interval=PT1S, 어제부터 사흘). 수동 확인까지 거래 목록을 '
                                     '500 으로 막았다가 풂. 승인 거래의 목록 날짜를 어제로 옮김(/_admin/backdate)'},
        'expected': {'chargeHttp': 1, 'approvals': 1, 'paidGrants': 1, 'final': 'SUCCEEDED',
                     'confirmedBy': 'reconciliation(APPLIED/EFFECT_APPLIED)', 'yesterday': '덜 읽음 → 다 읽음',
                     'todayListed': False},
        'actual': {'atStall': stalled, 'findHttpAtStall': finds_at_stall, 'incompleteLogsAtStall': incomplete_at_stall,
                   'attemptStatusSeen': seen, 'listedDates': sorted(listed_dates(run)),
                   'fakePg': http_and_effects(led), 'db': db, 'reconciliation': recon},
        'checks': [check('chargeHttp(승인 재전송 0)', led['httpRequests']['charge'], 1),
                   check('approvals', led['effects']['approvals'], 1),
                   check('paidGrants', sum(g['sourceKind'] == 'PAID' for g in db['grants']), 1),
                   check('final', db['attempts'][-1]['status'], 'SUCCEEDED'),
                   check('attemptCount', len(db['attempts']), 1),
                   check('목록 장애 동안 덜 읽음 로그', incomplete_at_stall > 0, True),
                   check('어제 다 읽음', [d['read'] for d in recon['days'] if d['day'] == day], ['t']),
                   check('오늘 목록 요청 0', today_kst() in listed_dates(run), False)],
        'limits': ['일반 복구는 수동 확인을 세운 뒤에도 backoff(unknown-recheck × 세대) 로 조회를 계속한다. 「복구가 멈춘 상태」는 '
                   '수동 확인 표시와 다음 조회까지의 틈(9s)으로 근사했다. 대사가 확정하지 못하고 복구가 먼저 확정하면 '
                   'applyCode=ALREADY_SETTLED 가 되고 verdict=inconclusive 다',
                   '수동 확인 전까지 거래 목록을 막은 것은 하네스의 장애 주입이다. 운영에서는 수집이 하루 한 번이라 그 틈이 저절로 생긴다',
                   '하루를 기다리지 않으려고 목록 거래의 날짜만 어제로 옮겼다(결제일자는 오늘 그대로). 실제 PG 에서 목록 날짜와 결제일자가 '
                   '같은 날이라는 것을 이 시나리오는 보지 않는다',
                   '한국 자정을 걸쳐 돌리면 하네스의 「어제」와 앱의 「어제」가 갈려 verdict 가 흔들린다'],
    }


def r2(run):
    run.app_args = COMMON_ARGS + COLLECT_ARGS
    # 그날 거래가 승인·취소 둘이라 한 쪽에 하나씩이면 날짜 하나가 두 쪽이다(최신순, hasMore·lastKey)
    run.fake_args = ['--list-page-size', '1']
    run.stop_fake()
    run.start_fake()
    run.start_app()
    run.seed()
    run.purchase()
    run.wait_attempt('SUCCEEDED')
    payment_key, order_id = run.sql('SELECT payment_key, order_id FROM billing_payment_attempts')[0]
    status, _, _ = run.fake_admin('POST', '/_admin/external-cancel',
                                  {'merchantId': FAKE_MID, 'paymentKey': payment_key, 'reason': 'merchant-console'})
    assert status == 200, status
    run.mark('external_cancel')
    day = backdate_order_to_yesterday(run, order_id)
    run.wait(lambda: run.scalar('SELECT status FROM billing_subscriptions') == 'ENDED', 30, '구독 종료')
    run.mark('subscription_ended')
    time.sleep(2)
    led, db, recon = run.ledger(), run.db_summary(), reconciliation_rows(run)
    cancel_rows = [s for s in recon['staged'] if s['remoteStatus'] == 'CANCELED']
    two_pages = run.app_log_count('result=Complete, pageCount=2, count=2')
    return {
        'inputs': {'action': 'fake PG /_admin/external-cancel 로 우리 서버를 거치지 않은 전액 취소',
                   'reconciliation': '앱이 스스로 수집(billing.collection.interval=PT1S, 어제부터 사흘). 승인·취소 거래의 목록 날짜를 '
                                     '어제로 옮김(/_admin/backdate), fake 목록 한 쪽 1건(--list-page-size 1)'},
        'expected': {'cancelHttpFromServer': 0, 'cancels': 1, 'activePaidGrants': 0, 'subscription': ['ENDED', 'REFUNDED'],
                     'refunds': [['RECONCILIATION', 'SUCCEEDED']], 'yesterdayPages': 2, 'todayListed': False},
        'actual': {'fakePg': http_and_effects(led), 'db': db, 'reconciliation': recon,
                   'twoPageReads': two_pages, 'listedDates': sorted(listed_dates(run))},
        'checks': [check('cancelHttp(우리 서버가 보낸 취소)', led['httpRequests']['cancel'], 0),
                   check('chargeHttp(시도당 1)', led['httpRequests']['charge'], 1),
                   check('cancels', led['effects']['cancels'], 1),
                   check('activePaidGrants', sum(g['sourceKind'] == 'PAID' and g['status'] == 'ACTIVE' for g in db['grants']), 0),
                   check('subscription', [db['subscription'][0]['status'], db['subscription'][0]['closedReason']],
                         ['ENDED', 'REFUNDED']),
                   check('refunds', [[r['origin'], r['status']] for r in db['refunds']], [['RECONCILIATION', 'SUCCEEDED']]),
                   check('취소 행 적용', [[s['status'], s['applyCode']] for s in cancel_rows], [['APPLIED', 'EFFECT_APPLIED']]),
                   check('어제를 두 쪽으로 다 읽음', two_pages > 0 and [d['read'] for d in recon['days'] if d['day'] == day] == ['t'], True),
                   check('오늘 목록 요청 0', today_kst() in listed_dates(run), False)],
        'limits': ['외부 취소는 fake 관리 경로가 만든다(실제 PG 상점 화면 취소를 증명하지 않는다)',
                   '하루를 기다리지 않으려고 목록 거래의 날짜만 어제로 옮겼다(결제일자는 오늘 그대로)'],
    }


# 갱신 때가 되게 한다. 첫 구매가 정한 기간 [T, T+1달) 을 한 달 앞으로 옮겨 [T-1달, T) 로 만든다(T 는 방금이라 끝이 지났다).
# 갱신 예정 기간 = anchor.periodAfter(옮긴 기간) = 원래 첫 기간이라 결과 TX 의 「바로 앞 기간」 검사와 맞는다. 첫 PAID 지급·구매 cycle 의
# 기간도 같이 옮겨야 갱신을 기다리는 동안 옛 PAID 가 Pro 를 주지 않는다. 달 계산이 anchor 와 같도록 서울 시간대에서 뺀다.
# shortcut: anchor 일이 29~31 이면 앞 달에서 말일로 당겨져 periodAfter 와 어긋날 수 있다 — 그런 날 돌리면 결과가 period_moved 로 갈린다
SHIFT_PERIOD_SQL = (
    "SET TIME ZONE 'Asia/Seoul'; "
    "UPDATE billing_subscriptions SET current_period_start = current_period_start - interval '1 month', "
    "current_period_end = current_period_end - interval '1 month' WHERE status = 'ACTIVE'; "
    "UPDATE billing_cycles SET period_start = period_start - interval '1 month', period_end = period_end - interval '1 month' "
    "WHERE kind = 'PURCHASE' AND status = 'PAID'; "
    "UPDATE billing_entitlement_grants SET starts_at = starts_at - interval '1 month', ends_at = ends_at - interval '1 month' "
    "WHERE source_kind = 'PAID' AND status = 'ACTIVE'")
RENEW_ARGS = ['--billing.tick.renew-interval=PT1S']


def billing_view(run):
    status, _, body = run.api('GET', f'/v1/workspaces/{run.workspace_id}/billing')
    d = (body or {}).get('data') or {}
    ent = d.get('entitlement') or {}
    return {'http': status, 'status': d.get('status'), 'closedReason': d.get('closedReason'),
            'currentPeriod': d.get('currentPeriod'), 'entitlementKind': ent.get('kind'), 'planCode': ent.get('planCode')}


def epoch(iso):
    return datetime.fromisoformat(iso).timestamp() if iso else None


def renewal_rows(run):
    return [dict(zip(['cycleId', 'kind', 'status', 'scheduledStart', 'scheduledEnd', 'attempts'], r)) for r in run.sql(
        "SELECT c.id, c.kind, c.status, extract(epoch FROM c.scheduled_period_start), extract(epoch FROM c.scheduled_period_end), "
        "count(a.id) FROM billing_cycles c LEFT JOIN billing_payment_attempts a ON a.cycle_id = c.id "
        "WHERE c.kind = 'RENEWAL' GROUP BY c.id ORDER BY c.created_at")]


def unpaid_notifications(run):
    return [r[0] for r in run.sql("SELECT user_id FROM notifications WHERE type = 'SUBSCRIPTION_ENDED_UNPAID' ORDER BY user_id")]


def renewal_setup(run):
    """정상 첫 구매 → 승인 확정 → 기간을 옮겨 갱신 때로. 첫 구매의 orderId 를 돌려준다."""
    run.app_args = COMMON_ARGS + RENEW_ARGS
    run.start_app()
    run.seed()
    run.purchase()
    run.wait_attempt('SUCCEEDED')
    # 갱신 거절은 빌링키를 지운다. 지워진 뒤에는 장부에서 못 읽으니 로그 비밀값 검사용으로 미리 담는다
    run.secrets.update(run.fake_billing_keys())
    first_order = run.attempt_rows()[0]['orderId']
    run.mark('first_purchase_succeeded')
    return first_order


def order_ledger(run, order_id):
    return run.fake_admin('GET', f'/_admin/ledger/orders/{urllib.parse.quote(order_id)}?merchantId={FAKE_MID}')[2]


def g1(run):
    first_order = renewal_setup(run)
    run.fault(op='charge', mode='DROP_RESPONSE_AFTER_EFFECT', match={}, times=1)
    run.sql(SHIFT_PERIOD_SQL)
    run.mark('period_shifted')
    seen = run.wait_attempt('UNKNOWN', seconds=30)
    during = billing_view(run)
    status_after_read = run.attempt_rows()[-1]['status']
    run.mark('billing_read_while_unknown', entitlementKind=during['entitlementKind'], attemptAfterRead=status_after_read)
    seen += run.wait_attempt('SUCCEEDED')
    time.sleep(2)  # 늦은 중복 승인·종료가 없는지 tick 몇 번을 더 본다
    after = billing_view(run)
    led, db, renewals = run.ledger(), run.db_summary(), renewal_rows(run)
    renewal_order = run.attempt_rows()[-1]['orderId']
    rled = order_ledger(run, renewal_order)
    sched = renewals[0] if renewals else {}
    period_ok = bool(after['currentPeriod']) and bool(sched) and (
        round(epoch(after['currentPeriod']['start'])) == round(float(sched['scheduledStart']))
        and round(epoch(after['currentPeriod']['end'])) == round(float(sched['scheduledEnd'])))
    # 찍은 조회가 불명 구간 안이었는지: 읽은 뒤에도 시도가 아직 확정 전이어야 한다
    reached = status_after_read in ('UNKNOWN', 'PROCESSING')
    return {
        'reachedTarget': reached,
        'inputs': {'periodShift': SHIFT_PERIOD_SQL, 'faults': [{'op': 'charge', 'mode': 'DROP_RESPONSE_AFTER_EFFECT', 'times': 1,
                                                                'note': '첫 구매 확정 뒤에 주입해 갱신 승인에만 걸림'}],
                   'config': {'billing.tick.renew-interval': 'PT1S'}},
        'expected': {'renewalChargeHttp': 1, 'renewalFindHttp': '>=1', 'renewalApprovals': 1, 'totalApprovals': 2,
                     'renewalCycles': 1, 'renewalAttempts': 1, 'whileUnknown': ['ACTIVE', 'RENEWAL_PENDING'],
                     'afterConfirm': ['ACTIVE', 'PAID', 'scheduledPeriod'], 'unpaidNotifications': 0},
        'actual': {'firstOrderId': first_order, 'renewalOrderId': renewal_order, 'attemptStatusSeen': seen,
                   'billingWhileUnknown': during, 'attemptStatusAfterRead': status_after_read, 'billingAfterConfirm': after,
                   'renewals': renewals, 'renewalLedger': rled, 'fakePg': http_and_effects(led), 'db': db},
        'checks': [check('갱신 승인 HTTP', rled['httpRequests']['charge'], 1),
                   check('갱신 조회 HTTP 1 이상', rled['httpRequests']['find'] >= 1, True),
                   check('갱신 승인 효과', rled['effects']['approvals'], 1),
                   check('첫 구매 승인 효과', order_ledger(run, first_order)['effects']['approvals'], 1),
                   check('승인 효과 합계', led['effects']['approvals'], 2),
                   check('UNKNOWN 을 거쳤다', 'UNKNOWN' in seen, True),
                   check('갱신 회차·시도', [(r['status'], r['attempts']) for r in renewals], [('PAID', '1')]),
                   check('불명 구간 요금제', [during['status'], during['entitlementKind']], ['ACTIVE', 'RENEWAL_PENDING']),
                   check('확정 뒤 요금제', [after['status'], after['entitlementKind']], ['ACTIVE', 'PAID']),
                   check('확정 뒤 기간 = 갱신 예정 기간', period_ok, True),
                   check('구독', [(s['status'], s['closedReason']) for s in db['subscription']], [('ACTIVE', '')]),
                   check('PAID 지급', sum(g['sourceKind'] == 'PAID' for g in db['grants']), 2),
                   check('종료 알림', len(unpaid_notifications(run)), 0)],
        'limits': ['갱신 때는 DB 의 기간 열을 한 달 앞으로 옮겨 만든다(앱 시계를 돌리지 않는다). 옮긴 열은 inputs.periodShift',
                   '불명 구간 요금제는 DB 폴링(200ms)으로 UNKNOWN 을 본 직후 한 번 읽는다. 읽은 뒤 시도가 이미 SUCCEEDED 면 '
                   'verdict=inconclusive 다'],
    }


def g2(run):
    first_order = renewal_setup(run)
    # fake 는 카드 종류를 빌링키 행에 둔다. 첫 승인 뒤 그 키를 「거절되는 카드」로 바꿔 갱신 승인만 403 REJECT_CARD_PAYMENT 가 된다
    with sqlite3.connect(run.tmp / 'fake.sqlite3', timeout=5) as c:
        flipped = c.execute("UPDATE billing_keys SET kind = 'decline'").rowcount
    run.mark('card_flipped_to_decline', rows=flipped)
    run.sql(SHIFT_PERIOD_SQL)
    run.mark('period_shifted')
    seen = run.wait_attempt('FAILED', seconds=30)
    run.wait(lambda: run.scalar('SELECT status FROM billing_subscriptions') == 'ENDED', 30, '구독 종료')
    run.mark('subscription_ended')
    run.wait(lambda: run.ledger()['httpRequests'].get('delete_key', 0) >= 1, 30, '빌링키 삭제 요청')
    run.mark('billing_key_delete_requested')
    time.sleep(2)
    view = billing_view(run)
    led, db, renewals = run.ledger(), run.db_summary(), renewal_rows(run)
    renewal_order = run.attempt_rows()[-1]['orderId']
    rled = order_ledger(run, renewal_order)
    notified = unpaid_notifications(run)
    methods = [r[0] for r in run.sql('SELECT status FROM billing_payment_methods ORDER BY created_at')]
    return {
        'inputs': {'periodShift': SHIFT_PERIOD_SQL,
                   'cardFlip': "fake sqlite: UPDATE billing_keys SET kind = 'decline' (첫 승인 뒤)",
                   'config': {'billing.tick.renew-interval': 'PT1S'}},
        'expected': {'renewalChargeHttp': 1, 'renewalApprovals': 0, 'totalApprovals': 1, 'renewal': ['ABANDONED', 1],
                     'subscription': ['ENDED', 'UNPAID'], 'billing': ['ENDED', 'UNPAID', 'FREE'],
                     'unpaidNotificationsPerAdmin': 1, 'deleteKeyHttp': 1},
        'actual': {'firstOrderId': first_order, 'renewalOrderId': renewal_order, 'attemptStatusSeen': seen, 'billing': view,
                   'renewals': renewals, 'renewalLedger': rled, 'notifiedUsers': len(notified), 'methods': methods,
                   'fakePg': http_and_effects(led), 'db': db},
        'checks': [check('갱신 승인 HTTP', rled['httpRequests']['charge'], 1),
                   check('갱신 승인 효과', rled['effects']['approvals'], 0),
                   check('승인 효과 합계', led['effects']['approvals'], 1),
                   check('갱신 회차·시도', [(r['status'], r['attempts']) for r in renewals], [('ABANDONED', '1')]),
                   check('구독', [(s['status'], s['closedReason']) for s in db['subscription']], [('ENDED', 'UNPAID')]),
                   check('요금제 조회', [view['status'], view['closedReason'], view['entitlementKind']], ['ENDED', 'UNPAID', 'FREE']),
                   check('RENEWAL_PENDING 지급 회수', [g['status'] for g in db['grants'] if g['sourceKind'] == 'RENEWAL_PENDING'], ['REVOKED']),
                   check('종료 알림(ADMIN 마다 한 건)', notified, sorted(run.users.values())),
                   check('빌링키 삭제 HTTP', led['httpRequests'].get('delete_key', 0), 1)],
        'limits': ['거절은 fake 장부의 카드 종류를 바꿔 만든다(실제 카드사 거절 코드 분류는 어댑터 시험 몫)',
                   '빌링키 삭제는 복구 tick 이 이어서 한다. 삭제 HTTP 가 나간 것까지만 본다'],
    }


NOT_SENT_LOG = '결제 승인 미전송 되돌림 완료'


def c1(run):
    """PG 가 연결을 받지 않다가 살아난다. 갱신 승인이 「보내지 못했음」으로 PENDING 에 되돌아가고, fake 를 다시 띄우면 같은 시도가 한 번만
    승인된다. 첫 구매는 정상으로 끝낸 뒤 fake 프로세스를 죽여 갱신 승인만 연결 거부를 겪게 한다."""
    first_order = renewal_setup(run)
    run.stop_fake()
    run.sql(SHIFT_PERIOD_SQL)
    run.mark('period_shifted')
    run.wait(lambda: run.app_log_count(NOT_SENT_LOG) >= 2, 30, '보내지 못했음 두 번')
    during = run.attempt_rows()[-1]
    not_sent_while_down = run.app_log_count(NOT_SENT_LOG)
    run.mark('not_sent_observed', count=not_sent_while_down, status=during['status'], firstDispatched=during['firstDispatched'])
    run.start_fake()
    seen = run.wait_attempt('SUCCEEDED')
    time.sleep(2)  # 늦은 중복 승인이 없는지 tick 몇 번을 더 본다
    led, db, renewals = run.ledger(), run.db_summary(), renewal_rows(run)
    renewal_order = run.attempt_rows()[-1]['orderId']
    rled = order_ledger(run, renewal_order)
    reached = not_sent_while_down >= 2 and during['orderId'] == renewal_order and 'UNKNOWN' not in seen
    return {
        'reachedTarget': reached,
        'inputs': {'periodShift': SHIFT_PERIOD_SQL, 'outage': 'fake PG 프로세스 SIGKILL(포트에 듣는 이 없음) → 「보내지 못했음」 두 번 '
                                                           '관측 → 같은 포트·같은 sqlite 로 다시 띄움',
                   'config': {'billing.tick.renew-interval': 'PT1S'}},
        'expected': {'notSentWhileDown': '>=2', 'renewalChargeHttp': 1, 'renewalApprovals': 1, 'totalApprovals': 2,
                     'renewal': [('PAID', '1')], 'unknownSeen': False},
        'actual': {'firstOrderId': first_order, 'renewalOrderId': renewal_order, 'notSentWhileDown': not_sent_while_down,
                   'attemptWhileDown': during, 'attemptStatusSeen': seen, 'renewals': renewals, 'renewalLedger': rled,
                   'fakePg': http_and_effects(led), 'db': db},
        'checks': [check('갱신 승인 HTTP(PG 가 받은 것)', rled['httpRequests']['charge'], 1),
                   check('갱신 승인 효과', rled['effects']['approvals'], 1),
                   check('승인 효과 합계', led['effects']['approvals'], 2),
                   check('갱신 회차·시도', [(r['status'], r['attempts']) for r in renewals], [('PAID', '1')]),
                   check('PAID 지급', sum(g['sourceKind'] == 'PAID' for g in db['grants']), 2),
                   check('연결 거부 동안 전송 기록 없음', [during['status'] in ('PENDING', 'PROCESSING'),
                                                    during['status'] != 'PENDING' or during['firstDispatched'] == 'f'],
                         [True, True]),
                   check('UNKNOWN 을 거치지 않음', 'UNKNOWN' in seen, False)],
        'limits': ['연결 거부는 fake 프로세스를 죽여 만든다(포트가 닫힘). 연결 시간 초과는 가르지 못해 결과 불명으로 간다(시험 안 함)',
                   '보내지 못했음 횟수는 앱 로그 문구로 센다. 실행 tick(1s)마다 한 번이다'],
    }


KEY_SKIPPED_LOG = '결제 빌링키 삭제 건너뜀'
# 삭제 worker(복구 tick)를 느리게 돌려, 첫 구매 거절이 남긴 키 삭제 의도가 다시 등록하는 동안 살아 있게 한다
SLOW_RECOVER_ARGS = ['--billing.lease=PT8S', '--billing.unknown-recheck=PT2S', '--billing.tick.execute-interval=PT1S',
                     '--billing.tick.recover-interval=PT20S']


def methods_of(run, workspace_id):
    return [dict(zip(['status', 'hasKey', 'deletionRequested'], r)) for r in run.sql(
        "SELECT m.status, m.billing_key_ciphertext IS NOT NULL, m.key_deletion_requested_at IS NOT NULL "
        "FROM billing_payment_methods m JOIN billing_subscriptions s ON s.id = m.subscription_id "
        f"WHERE s.workspace_id = '{workspace_id}' ORDER BY m.created_at")]


def k1(run):
    """D04 6번 — 같은 카드는 같은 키. 거절되는 카드로 산 첫 구매가 확정 거절돼 그 키의 삭제 의도가 남은 채로, 같은 카드(한도를 올려 이제
    승인되는)를 다시 등록해 구매한다. fake 는 같은 카드에 같은 빌링키를 준다. 삭제 worker 는 그 키를 가리키는 살아 있는 수단을 보고 PG 에서
    지우지 않는다."""
    run.app_args = SLOW_RECOVER_ARGS
    run.start_app()
    run.seed()
    card = 'card-' + uuid.uuid4().hex
    run.purchase(kind='decline', card=card)
    seen = run.wait_attempt('FAILED')
    declined = methods_of(run, run.workspace_id)
    run.mark('first_purchase_declined', methods=declined)
    run.purchase(kind='approve', card=card)
    seen += run.wait_attempt('SUCCEEDED')
    run.wait(lambda: run.app_log_count(KEY_SKIPPED_LOG) >= 1, 60, '삭제 의도 닫힘(지우지 않음)')
    run.mark('key_deletion_skipped')
    time.sleep(2)
    led, db, methods = run.ledger(), run.db_summary(), methods_of(run, run.workspace_id)
    keys = run.fake_billing_keys()
    return {
        'inputs': {'card': '같은 card 값으로 두 번 등록(첫 번째 decline, 두 번째 approve)',
                   'config': {'billing.tick.recover-interval': 'PT20S'}},
        'expected': {'attempts': ['FAILED', 'SUCCEEDED'], 'approvals': 1, 'fakeBillingKeys': 1, 'deleteKeyHttp': 0,
                     'methods': [['REVOKED', 'f', 't'], ['ACTIVE', 't', 'f']], 'subscription': 'ACTIVE'},
        'actual': {'attemptStatusSeen': seen, 'methodsAfterDecline': declined, 'methods': methods,
                   'fakeBillingKeyCount': len(keys), 'fakePg': http_and_effects(led), 'db': db},
        'checks': [check('시도', [a['status'] for a in db['attempts']], ['FAILED', 'SUCCEEDED']),
                   check('거절 뒤 삭제 의도', declined[0]['deletionRequested'], 't'),
                   check('approvals', led['effects']['approvals'], 1),
                   check('chargeHttp(시도당 1)', led['httpRequests']['charge'], 2),
                   check('fake 빌링키 수(같은 카드 = 같은 키)', len(keys), 1),
                   check('빌링키 삭제 HTTP', led['httpRequests'].get('delete_key', 0), 0),
                   check('수단', [[m['status'], m['hasKey'], m['deletionRequested']] for m in methods],
                         [['REVOKED', 'f', 't'], ['ACTIVE', 't', 'f']]),
                   check('구독', db['subscription'][0]['status'], 'ACTIVE'),
                   check('등록', [s['status'] for s in db['setups']], ['ISSUED', 'ISSUED'])],
        'limits': ['삭제 worker 가 두 번째 등록보다 먼저 돌면 키를 PG 에서 지운 뒤 같은 카드가 같은 키로 다시 등록된다(구매는 같게 성공). '
                   '그 순서를 피하려고 복구 tick 을 20초로 늦췄다 — 그래도 앞서면 「빌링키 삭제 HTTP」 검사가 실패한다',
                   '거절은 fake 결제창에서 고른 카드 종류로 만든다(실제 카드사 거절 분류는 어댑터 시험 몫)'],
    }


def shift_period_sql(workspace_id):
    """SHIFT_PERIOD_SQL 을 한 공간에만."""
    sub = f"(SELECT id FROM billing_subscriptions WHERE workspace_id = '{workspace_id}')"
    return ("SET TIME ZONE 'Asia/Seoul'; "
            "UPDATE billing_subscriptions SET current_period_start = current_period_start - interval '1 month', "
            "current_period_end = current_period_end - interval '1 month' "
            f"WHERE status = 'ACTIVE' AND workspace_id = '{workspace_id}'; "
            "UPDATE billing_cycles SET period_start = period_start - interval '1 month', "
            "period_end = period_end - interval '1 month' "
            f"WHERE kind = 'PURCHASE' AND status = 'PAID' AND subscription_id = {sub}; "
            "UPDATE billing_entitlement_grants SET starts_at = starts_at - interval '1 month', "
            "ends_at = ends_at - interval '1 month' "
            f"WHERE source_kind = 'PAID' AND status = 'ACTIVE' AND subscription_id = {sub}")


def cancel_subscription(run, workspace_id):
    version = int(run.scalar(f"SELECT version FROM billing_subscriptions WHERE workspace_id = '{workspace_id}'"))
    status, _, body = run.api('POST', f'/v1/workspaces/{workspace_id}/billing/subscription/cancel',
                              {'requestKey': str(uuid.uuid4()), 'expectedVersion': version})
    assert status == 200, (status, body)


def subscription_of(run, workspace_id):
    return run.sql("SELECT status, coalesce(closed_reason, '') FROM billing_subscriptions "
                   f"WHERE workspace_id = '{workspace_id}'")[0]


def k2(run):
    """두 공간이 같은 카드를 등록한다(같은 빌링키). 첫 공간이 해지 예약 뒤 기간 끝으로 끝나 그 수단의 키 삭제 의도가 생겨도 PG 에서 지우지
    않고, 다른 공간의 갱신 승인이 그 키로 나간다. 다른 공간도 끝나면(마지막 수단) 그때 지운다."""
    run.app_args = COMMON_ARGS + RENEW_ARGS
    run.start_app()
    run.seed()
    card = 'card-' + uuid.uuid4().hex
    first, second = run.workspace_id, run.other_workspace_id
    run.purchase(card=card, workspace_id=first)
    run.wait_attempt('SUCCEEDED')
    run.purchase(card=card, workspace_id=second)
    run.wait(lambda: [a['status'] for a in run.attempt_rows()] == ['SUCCEEDED', 'SUCCEEDED'], 60, '두 구매 승인')
    keys = run.fake_billing_keys()
    run.mark('both_purchased', fakeBillingKeys=len(keys))

    cancel_subscription(run, first)
    run.sql(shift_period_sql(first))
    run.wait(lambda: subscription_of(run, first) == ['ENDED', 'EXPIRED'], 30, '첫 공간 종료')
    run.wait(lambda: run.app_log_count(KEY_SKIPPED_LOG) >= 1, 30, '첫 공간 키 삭제 의도 닫힘(지우지 않음)')
    run.mark('first_ended_key_kept')
    delete_after_first = run.ledger()['httpRequests'].get('delete_key', 0)

    run.sql(shift_period_sql(second))
    run.mark('second_period_shifted')
    run.wait(lambda: len(run.attempt_rows()) == 3 and run.attempt_rows()[-1]['status'] == 'SUCCEEDED', 60, '둘째 공간 갱신 승인')
    renewal = renewal_rows(run)
    renewal_order = run.attempt_rows()[-1]['orderId']
    rled = order_ledger(run, renewal_order)

    cancel_subscription(run, second)
    run.sql(shift_period_sql(second))
    run.wait(lambda: subscription_of(run, second) == ['ENDED', 'EXPIRED'], 30, '둘째 공간 종료')
    run.wait(lambda: run.ledger()['httpRequests'].get('delete_key', 0) >= 1, 30, '마지막 수단 종료 뒤 키 삭제')
    time.sleep(2)
    led, db = run.ledger(), run.db_summary()
    return {
        'inputs': {'card': '두 공간이 같은 card 값으로 등록', 'periodShift': '공간별 shift_period_sql',
                   'config': {'billing.tick.renew-interval': 'PT1S'}},
        'expected': {'fakeBillingKeys': 1, 'deleteKeyHttpAfterFirstEnded': 0, 'renewalApprovals': 1,
                     'totalApprovals': 3, 'deleteKeyHttpAfterBothEnded': 1},
        'actual': {'fakeBillingKeyCount': len(keys), 'deleteKeyHttpAfterFirstEnded': delete_after_first,
                   'renewals': renewal, 'renewalLedger': rled, 'firstMethods': methods_of(run, first),
                   'secondMethods': methods_of(run, second), 'fakePg': http_and_effects(led), 'db': db},
        'checks': [check('fake 빌링키 수(같은 카드 = 같은 키)', len(keys), 1),
                   check('첫 공간이 끝나도 키 삭제 HTTP 없음', delete_after_first, 0),
                   check('둘째 공간 갱신 승인 HTTP', rled['httpRequests']['charge'], 1),
                   check('둘째 공간 갱신 승인 효과', rled['effects']['approvals'], 1),
                   check('갱신 회차', [(r['status'], r['attempts']) for r in renewal], [('PAID', '1')]),
                   check('승인 효과 합계', led['effects']['approvals'], 3),
                   check('마지막 수단이 끝난 뒤 키 삭제 HTTP', led['httpRequests'].get('delete_key', 0), 1),
                   check('fake 에 남은 키', run.fake_billing_keys(), []),
                   check('구독', sorted(tuple(x) for x in run.sql('SELECT status, closed_reason FROM billing_subscriptions')),
                         [('ENDED', 'EXPIRED'), ('ENDED', 'EXPIRED')])],
        'limits': ['공간 종료는 해지 예약 + 기간 열을 옮겨 갱신 tick 이 끝내게 만든다(앱 시계를 돌리지 않는다)',
                   '같은 키는 fake 결제창의 card 값으로 만든다. 페이플이 같은 카드에 같은 키를 주는지는 페이플팀 답변 수준이다(R12)'],
    }


RUNNERS = {'A1': a1, 'A2': a2, 'A3': a3, 'A4': a4, 'A5': a5, 'B1': b1, 'R1': r1, 'R2': r2, 'G1': g1, 'G2': g2,
           'C1': c1, 'K1': k1, 'K2': k2}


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
