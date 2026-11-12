#!/usr/bin/env python3
"""결제 장애 실험용 독립 fake PG 서버 (표준 라이브러리만 사용).

실제 PG 가 아닙니다. 장부(sqlite)는 앱 DB 와 완전히 별개이며 서버 재시작 뒤에도 유지됩니다.
승인·조회·취소는 페이플처럼 굽니다(D04): 멱등키가 없고, 같은 주문번호의 두 번째 승인은 거절 코드로 답하며 원 결과를 주지 않고,
조회·취소는 주문번호 + 결제일자(KST)가 맞아야 찾습니다. 카드 발급과 거래 목록은 아직 옛 모양입니다(다음 묶음 2b·2c).
"""
import argparse
import base64
import hashlib
import html
import json
import re
import socket
import sqlite3
import sys
import threading
import time
import traceback
import uuid
from contextlib import contextmanager
from datetime import datetime, timedelta, timezone

KST = timezone(timedelta(hours=9))
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qsl, unquote, urlencode, urlsplit, urlunsplit

CARD_PREFIX = {
    'fake-auth-approve-': 'approve',
    'fake-auth-decline-': 'decline',
    'fake-auth-noresponse-': 'noresponse',
    'fake-auth-issuefail-': 'issuefail',
}
OPS = {'issue', 'charge', 'cancel', 'find', 'transactions'}
MODES = {'DROP_RESPONSE_AFTER_EFFECT', 'FAIL_BEFORE_EFFECT_500', 'TIMEOUT_BEFORE_EFFECT',
         'DELAY_AFTER_EFFECT', 'HOLD_AFTER_EFFECT'}
HOLD_TIMEOUT_SECONDS = 60

SCHEMA = """
CREATE TABLE IF NOT EXISTS billing_keys(
  merchant_id TEXT, billing_key TEXT, customer_key TEXT, kind TEXT, auth_key TEXT, issuer TEXT,
  PRIMARY KEY(merchant_id, billing_key));
CREATE UNIQUE INDEX IF NOT EXISTS ux_auth_key ON billing_keys(merchant_id, auth_key);
CREATE TABLE IF NOT EXISTS payments(
  merchant_id TEXT, payment_key TEXT, order_id TEXT, order_name TEXT, billing_key TEXT,
  amount INTEGER, status TEXT, approved_at TEXT,
  PRIMARY KEY(merchant_id, payment_key));
CREATE UNIQUE INDEX IF NOT EXISTS ux_order ON payments(merchant_id, order_id);
CREATE TABLE IF NOT EXISTS transactions(
  transaction_key TEXT PRIMARY KEY, merchant_id TEXT, payment_key TEXT, order_id TEXT,
  status TEXT, amount INTEGER, transaction_at TEXT, cancel_reason TEXT);
CREATE INDEX IF NOT EXISTS ix_tx ON transactions(merchant_id, transaction_at, transaction_key);
CREATE TABLE IF NOT EXISTS idem(
  merchant_id TEXT, idem_key TEXT, fingerprint TEXT, status INTEGER, body TEXT,
  PRIMARY KEY(merchant_id, idem_key));
CREATE TABLE IF NOT EXISTS http_log(
  id INTEGER PRIMARY KEY AUTOINCREMENT, merchant_id TEXT, op TEXT, order_id TEXT, replay INTEGER DEFAULT 0);
"""


def h8(s):
    return hashlib.sha256(s.encode()).hexdigest()[:8] if s else None


def fmt(dt):
    return dt.astimezone(timezone.utc).strftime('%Y-%m-%dT%H:%M:%S.') + '%03dZ' % (dt.microsecond // 1000)


def norm_ts(s):
    """ISO 문자열을 UTC 'Z' 밀리초 형식으로 통일합니다(쿼리의 '+' 가 공백이 된 경우도 복원)."""
    dt = datetime.fromisoformat(str(s).strip().replace(' ', '+').replace('Z', '+00:00'))
    if dt.tzinfo is None:
        dt = dt.replace(tzinfo=timezone.utc)
    return fmt(dt)


class Dropped(Exception):
    """응답 없이 연결을 닫습니다."""


class Pg:
    def __init__(self, db_path, merchants, allowed):
        self.conn = sqlite3.connect(db_path, check_same_thread=False, isolation_level=None)
        self.conn.row_factory = sqlite3.Row
        self.conn.executescript(SCHEMA)
        self.merchants = merchants  # secret -> merchantId
        self.allowed = allowed
        self.lock = threading.RLock()  # DB 직렬화(효과+멱등 레코드를 한 트랜잭션으로)
        self.mem = threading.Lock()  # 장애·barrier·시계 등 메모리 상태
        self.faults, self.barriers, self.inflight = [], {}, set()
        self.offset, self.fault_seq = 0.0, 0

    # ---- DB 보조 ----
    @contextmanager
    def tx(self):
        with self.lock:
            self.conn.execute('BEGIN IMMEDIATE')
            try:
                yield self.conn
            except BaseException:
                self.conn.execute('ROLLBACK')
                raise
            self.conn.execute('COMMIT')

    def q(self, sql, args=()):
        with self.lock:
            return self.conn.execute(sql, args).fetchall()

    def now(self):
        with self.mem:
            return fmt(datetime.now(timezone.utc) + timedelta(seconds=self.offset))

    def auth(self, header):
        try:
            scheme, tok = (header or '').split(' ', 1)
            secret = base64.b64decode(tok).decode().split(':', 1)[0]
            return self.merchants.get(secret) if scheme.lower() == 'basic' else None
        except Exception:
            return None

    def log_request(self, m, op, order_id):
        with self.lock:
            return self.conn.execute('INSERT INTO http_log(merchant_id, op, order_id) VALUES(?,?,?)',
                                     (m, op, order_id)).lastrowid

    # ---- 장애 ----
    def take_fault(self, op, ctx):
        with self.mem:
            for f in self.faults:
                if f['op'] == op and all(str(ctx.get(k)) == str(v) for k, v in f['match'].items()):
                    f['times'] -= 1
                    taken = dict(f)
                    if f['times'] <= 0:
                        self.faults.remove(f)
                    return taken
        return None

    def barrier(self, name):
        with self.mem:
            return self.barriers.setdefault(name, {'event': threading.Event(), 'waiting': 0})

    def hold(self, name):
        b = self.barrier(name)
        with self.mem:
            b['waiting'] += 1
        try:
            b['event'].wait(HOLD_TIMEOUT_SECONDS)
        finally:
            with self.mem:
                b['waiting'] -= 1

    # ---- 실행(멱등키는 카드 발급만) ----
    def execute(self, m, fn, ctx, body, idem, fp, log_id):
        """(status, body, replay, drop) 반환. 효과와 멱등 레코드는 한 트랜잭션."""
        with self.tx() as c:
            if idem:
                with self.mem:
                    busy = (m, idem) in self.inflight
                if busy:
                    return 409, {'code': 'IDEMPOTENT_REQUEST_PROCESSING', 'message': '처리 중인 요청입니다.'}, False, False
                row = c.execute('SELECT * FROM idem WHERE merchant_id=? AND idem_key=?', (m, idem)).fetchone()
                if row:
                    if row['fingerprint'] != fp:
                        return 422, {'code': 'IDEMPOTENT_REQUEST_BODY_MISMATCH',
                                     'message': '같은 멱등키에 다른 요청 본문입니다.'}, False, False
                    c.execute('UPDATE http_log SET replay=1 WHERE id=?', (log_id,))
                    return row['status'], json.loads(row['body']), True, False
            status, resp, drop = fn(c, m, ctx, body, self.now(), self)
            if idem:
                c.execute('INSERT INTO idem VALUES(?,?,?,?,?)', (m, idem, fp, status, json.dumps(resp)))
            return status, resp, False, drop

    def reset(self):
        with self.tx() as c:
            for t in ('billing_keys', 'payments', 'transactions', 'idem', 'http_log'):
                c.execute('DELETE FROM ' + t)
        with self.mem:
            self.faults.clear()
            self.inflight.clear()
            self.offset = 0.0
            for b in self.barriers.values():
                b['event'].set()
            self.barriers.clear()


# ---- PG 연산 (트랜잭션 안에서 실행, (status, body, drop) 반환) ----
def err(status, code, msg):
    return status, {'code': code, 'message': msg}, False


def payment_view(c, m, p):
    cancels = [{'transactionKey': t['transaction_key'], 'canceledAt': t['transaction_at'],
                'cancelAmount': t['amount'], 'cancelReason': t['cancel_reason']}
               for t in c.execute("SELECT * FROM transactions WHERE merchant_id=? AND payment_key=? AND status='CANCELED' "
                                  'ORDER BY transaction_at, transaction_key', (m, p['payment_key']))]
    return {'paymentKey': p['payment_key'], 'orderId': p['order_id'], 'orderName': p['order_name'],
            'status': p['status'], 'totalAmount': p['amount'], 'approvedAt': p['approved_at'],
            'currency': 'KRW', 'cancels': cancels}


def add_tx(c, m, p, status, amount, at, reason=None):
    c.execute('INSERT INTO transactions VALUES(?,?,?,?,?,?,?,?)',
              ('txn_' + uuid.uuid4().hex, m, p['payment_key'], p['order_id'], status, amount, at, reason))


def op_issue(c, m, ctx, body, now, pg):
    auth_key, customer_key = body.get('authKey'), body.get('customerKey')
    if not isinstance(auth_key, str) or not isinstance(customer_key, str) or not customer_key:
        return err(400, 'INVALID_REQUEST', 'authKey, customerKey 가 필요합니다.')
    kind = next((k for p, k in CARD_PREFIX.items() if auth_key.startswith(p)), None)
    if kind is None:
        return err(400, 'INVALID_AUTH_KEY', '알 수 없는 authKey 입니다.')
    if kind == 'issuefail':
        return err(400, 'INVALID_CARD_COMPANY', '카드 등록이 거절되었습니다.')
    if c.execute('SELECT 1 FROM billing_keys WHERE merchant_id=? AND auth_key=?', (m, auth_key)).fetchone():
        return err(400, 'ALREADY_USED_AUTH_KEY', '이미 사용된 authKey 입니다.')
    bk = 'bk_' + uuid.uuid4().hex
    c.execute('INSERT INTO billing_keys VALUES(?,?,?,?,?,?)', (m, bk, customer_key, kind, auth_key, '11'))
    return 200, {'billingKey': bk, 'customerKey': customer_key,
                 'card': {'number': '1234****5678', 'issuerCode': '11'}}, False


def op_charge(c, m, ctx, body, now, pg):
    b = c.execute('SELECT * FROM billing_keys WHERE merchant_id=? AND billing_key=?', (m, ctx['billingKey'])).fetchone()
    if not b:
        return err(404, 'NOT_FOUND_BILLING_KEY', '없는 빌링키입니다.')
    amount, order_id, order_name = body.get('amount'), body.get('orderId'), body.get('orderName')
    if (not isinstance(amount, int) or isinstance(amount, bool) or amount <= 0
            or not isinstance(order_id, str) or not order_id or not isinstance(order_name, str)):
        return err(400, 'INVALID_REQUEST', 'amount(양의 정수), orderId, orderName 이 필요합니다.')
    if body.get('customerKey') != b['customer_key']:
        return err(400, 'INVALID_CUSTOMER_KEY', 'customerKey 가 일치하지 않습니다.')
    if c.execute('SELECT 1 FROM payments WHERE merchant_id=? AND order_id=?', (m, order_id)).fetchone():
        return err(409, 'DUPLICATED_ORDER_ID', '이미 사용된 orderId 입니다.')
    if b['kind'] == 'decline':
        return err(403, 'REJECT_CARD_PAYMENT', '카드 승인이 거절되었습니다.')
    p = {'payment_key': 'pay_' + uuid.uuid4().hex, 'order_id': order_id, 'order_name': order_name,
         'amount': amount, 'status': 'DONE', 'approved_at': now}
    c.execute('INSERT INTO payments VALUES(?,?,?,?,?,?,?,?)',
              (m, p['payment_key'], order_id, order_name, ctx['billingKey'], amount, 'DONE', now))
    add_tx(c, m, p, 'DONE', amount, now)
    return 200, {'paymentKey': p['payment_key'], 'orderId': order_id, 'status': 'DONE', 'totalAmount': amount,
                 'approvedAt': now, 'currency': 'KRW'}, b['kind'] == 'noresponse'


def op_delete_key(c, m, ctx, body, now, pg):
    """토스 `DELETE /v1/billing/{billingKey}` 흉내(APP-1559). 성공은 빈 본문 200. 거래 기록(payments·transactions)은 지우지 않는다."""
    n = c.execute('DELETE FROM billing_keys WHERE merchant_id=? AND billing_key=?', (m, ctx['billingKey'])).rowcount
    if not n:
        return err(404, 'NOT_FOUND_BILLING_KEY', '없는 빌링키입니다.')
    return 200, {}, False


def pay_date(ts):
    """결제일자 = 승인 시각의 한국 날짜(YYYYMMDD)."""
    return datetime.fromisoformat(ts.replace('Z', '+00:00')).astimezone(KST).strftime('%Y%m%d')


def payment_on(c, m, order_id, date):
    """주문번호 + 결제일자로 찾습니다. 날짜가 다르면 없는 것과 같습니다(페이플 PCHK0002)."""
    p = c.execute('SELECT * FROM payments WHERE merchant_id=? AND order_id=?', (m, order_id)).fetchone()
    return p if p and pay_date(p['approved_at']) == date else None


def valid_date(v):
    return isinstance(v, str) and re.fullmatch(r'\d{8}', v) is not None


def op_find(c, m, ctx, body, now, pg):
    date = ctx['query'].get('payDate')
    if not valid_date(date):
        return err(400, 'INVALID_REQUEST', 'payDate(YYYYMMDD) 가 필요합니다.')
    p = payment_on(c, m, ctx['orderId'], date)
    if not p:
        return err(404, 'NOT_FOUND_PAYMENT', '결제를 찾을 수 없습니다.')
    return 200, payment_view(c, m, p), False


def do_cancel(c, m, payment_key, reason, now):
    p = c.execute('SELECT * FROM payments WHERE merchant_id=? AND payment_key=?', (m, payment_key)).fetchone()
    if not p:
        return err(404, 'NOT_FOUND_PAYMENT', '결제를 찾을 수 없습니다.')
    if p['status'] == 'CANCELED':
        return err(409, 'ALREADY_CANCELED_PAYMENT', '이미 취소된 결제입니다.')
    c.execute("UPDATE payments SET status='CANCELED' WHERE merchant_id=? AND payment_key=?", (m, payment_key))
    add_tx(c, m, p, 'CANCELED', p['amount'], now, reason)
    p = c.execute('SELECT * FROM payments WHERE merchant_id=? AND payment_key=?', (m, payment_key)).fetchone()
    return 200, payment_view(c, m, p), False


def op_cancel(c, m, ctx, body, now, pg):
    """주문번호 + 결제일자 + 금액으로 전액 취소합니다. 멱등키는 없습니다.
    이미 취소된 주문과 없는 주문은 같은 코드(409 CANCEL_UNAVAILABLE)입니다 — 페이플 PAYC0007 처럼 응답만으로는 둘을 가르지 못합니다."""
    date, amount = body.get('payDate'), body.get('cancelAmount')
    if not valid_date(date) or not isinstance(amount, int) or isinstance(amount, bool) or amount <= 0:
        return err(400, 'INVALID_REQUEST', 'payDate(YYYYMMDD), cancelAmount(양의 정수) 가 필요합니다.')
    p = payment_on(c, m, ctx['orderId'], date)
    if not p or p['status'] == 'CANCELED':
        return err(409, 'CANCEL_UNAVAILABLE', '이미 취소됐거나 찾을 수 없는 결제입니다.')
    if amount != p['amount']:
        return err(400, 'INVALID_REQUEST', '전액 취소만 됩니다.')
    return do_cancel(c, m, p['payment_key'], body.get('cancelReason') or 'cancel', now)


def op_transactions(c, m, ctx, body, now, pg):
    q = ctx['query']
    try:
        limit = int(q.get('limit', 100))
        if limit < 1:
            raise ValueError
        limit = min(limit, 100)
        where, args = ['merchant_id=?'], [m]
        if q.get('startDate'):
            where.append('transaction_at >= ?')
            args.append(norm_ts(q['startDate']))
        if q.get('endDate'):
            where.append('transaction_at < ?')
            args.append(norm_ts(q['endDate']))
    except ValueError:
        return err(400, 'INVALID_REQUEST', 'limit, startDate, endDate 형식이 올바르지 않습니다.')
    if q.get('startingAfter'):
        cur = c.execute('SELECT transaction_at, transaction_key FROM transactions WHERE merchant_id=? AND transaction_key=?',
                        (m, q['startingAfter'])).fetchone()
        if not cur:
            return err(400, 'INVALID_STARTING_AFTER', '없는 startingAfter 입니다.')
        where.append('(transaction_at > ? OR (transaction_at = ? AND transaction_key > ?))')
        args += [cur[0], cur[0], cur[1]]
    rows = c.execute('SELECT * FROM transactions WHERE ' + ' AND '.join(where) +
                     ' ORDER BY transaction_at, transaction_key LIMIT ?', args + [limit]).fetchall()
    return 200, [{'transactionKey': r['transaction_key'], 'paymentKey': r['payment_key'], 'orderId': r['order_id'],
                  'status': r['status'], 'amount': r['amount'], 'currency': 'KRW',
                  'transactionAt': r['transaction_at']} for r in rows], False


ROUTES = [
    ('POST', re.compile(r'^/v1/billing/authorizations/issue$'), 'issue', op_issue),
    ('POST', re.compile(r'^/v1/billing/([^/]+)$'), 'charge', op_charge),
    ('DELETE', re.compile(r'^/v1/billing/([^/]+)$'), 'delete_key', op_delete_key),
    ('GET', re.compile(r'^/v1/payments/orders/([^/]+)$'), 'find', op_find),
    ('POST', re.compile(r'^/v1/payments/orders/([^/]+)/cancel$'), 'cancel', op_cancel),
    ('GET', re.compile(r'^/v1/transactions$'), 'transactions', op_transactions),
]


class Handler(BaseHTTPRequestHandler):
    pg = None  # 서버 기동 때 주입
    server_version = 'FakePG/1.0'

    def log_message(self, *a):
        pass

    def do_GET(self):
        self.dispatch('GET')

    def do_POST(self):
        self.dispatch('POST')

    def do_DELETE(self):
        self.dispatch('DELETE')

    # ---- 응답 ----
    def send(self, status, obj):
        data = json.dumps(obj, ensure_ascii=False).encode()
        self.rec['result'] = status
        self.send_response(status)
        self.send_header('Content-Type', 'application/json; charset=utf-8')
        self.send_header('Content-Length', str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def redirect(self, url):
        self.rec['result'] = 302
        self.send_response(302)
        self.send_header('Location', url)
        self.send_header('Content-Length', '0')
        self.end_headers()

    def read_body(self):
        n = int(self.headers.get('Content-Length') or 0)
        raw = self.rfile.read(n) if n else b''
        if not raw:
            return {}
        try:
            body = json.loads(raw)
        except ValueError:
            return None
        return body if isinstance(body, dict) else None

    def dispatch(self, method):
        self.rec = {'ts': fmt(datetime.now(timezone.utc)), 'method': method}
        try:
            u = urlsplit(self.path)
            query = dict(parse_qsl(u.query))
            if u.path.startswith('/_admin/'):
                self.admin(method, u.path, query)
            elif u.path.startswith('/authorize'):
                self.authorize(u.path, query)
            else:
                self.api(method, u.path, query)
        except Dropped:
            self.rec['result'] = 'dropped'
            try:
                self.connection.shutdown(socket.SHUT_RDWR)
            except OSError:
                pass
        except (BrokenPipeError, ConnectionResetError):
            self.rec['result'] = 'client_gone'
        except Exception:
            traceback.print_exc(file=sys.stderr)
            try:
                self.send(500, {'code': 'FAKE_PG_INTERNAL', 'message': '내부 오류'})
            except OSError:
                pass
        finally:
            self.close_connection = True
            print(json.dumps({k: v for k, v in self.rec.items() if v is not None}, ensure_ascii=False), flush=True)

    # ---- PG API ----
    def api(self, method, path, query):
        pg = self.pg
        route = next(((op, fn, rx.match(path)) for mt, rx, op, fn in ROUTES if mt == method and rx.match(path)), None)
        if not route:
            return self.send(404, {'code': 'NOT_FOUND', 'message': '없는 경로입니다.'})
        op, fn, mt = route
        m = pg.auth(self.headers.get('Authorization'))
        self.rec['op'] = op
        if not m:
            return self.send(401, {'code': 'UNAUTHORIZED_KEY', 'message': '인증되지 않은 시크릿 키입니다.'})
        self.rec['merchantId'] = m
        body = self.read_body() if method == 'POST' else {}
        if body is None:
            return self.send(400, {'code': 'INVALID_REQUEST', 'message': '본문이 JSON 객체가 아닙니다.'})
        # 멱등키는 카드 발급만 받는다(다음 묶음 2b 에서 발급이 바뀐다). 승인·취소의 헤더는 무시한다
        idem = self.headers.get('Idempotency-Key') if op == 'issue' else None
        if idem is not None and not (1 <= len(idem) <= 300):
            return self.send(400, {'code': 'INVALID_IDEMPOTENCY_KEY', 'message': '멱등키는 1~300자입니다.'})
        ctx = {'query': query}
        g = unquote(mt.group(1)) if mt.groups() else None
        if op == 'charge':
            ctx.update(billingKey=g, orderId=body.get('orderId'))
        elif op == 'delete_key':
            ctx['billingKey'] = g
        elif path.startswith('/v1/payments/orders/'):
            ctx['orderId'] = g
        self.rec.update(orderId=ctx.get('orderId'), paymentKey=ctx.get('paymentKey'), idem=h8(idem),
                        billingKey=h8(ctx.get('billingKey')))
        log_id = pg.log_request(m, op, ctx.get('orderId') if isinstance(ctx.get('orderId'), str) else None)
        fault = pg.take_fault(op, ctx)
        mode = fault['mode'] if fault else None
        self.rec['fault'] = mode
        delay = (fault or {}).get('delayMs', 0) / 1000
        if mode == 'FAIL_BEFORE_EFFECT_500':
            return self.send(500, {'code': 'FAKE_PG_FAULT', 'message': '주입된 장애(효과 없음)'})
        if mode == 'TIMEOUT_BEFORE_EFFECT':
            if idem:
                with pg.mem:
                    pg.inflight.add((m, idem))
            try:
                time.sleep(delay)
            finally:
                with pg.mem:
                    pg.inflight.discard((m, idem))
            raise Dropped
        fp = hashlib.sha256((method + path + json.dumps(body, sort_keys=True)).encode()).hexdigest()
        status, resp, replay, drop = pg.execute(m, fn, ctx, body, idem, fp, log_id)
        self.rec['replay'] = replay or None
        if mode == 'DROP_RESPONSE_AFTER_EFFECT' or drop:
            raise Dropped
        if mode == 'DELAY_AFTER_EFFECT':
            time.sleep(delay)
        elif mode == 'HOLD_AFTER_EFFECT':
            pg.hold(fault['barrier'])
        self.send(status, resp)

    # ---- 카드 인증 페이지 ----
    def redirect_ok(self, url):
        return any(url.startswith(p) and (len(url) == len(p) or url[len(p)] in ':/?#') for p in self.pg.allowed)

    @staticmethod
    def append_query(url, params):
        u = urlsplit(url)
        return urlunsplit((u.scheme, u.netloc, u.path, u.query + ('&' if u.query else '') + urlencode(params), u.fragment))

    def authorize(self, path, q):
        self.rec['op'] = 'authorize'
        ok, fail = q.get('successUrl', ''), q.get('failUrl', '')
        if not self.redirect_ok(ok) or not self.redirect_ok(fail) or not q.get('customerKey'):
            return self.send(400, {'code': 'INVALID_REDIRECT_URL', 'message': '허용되지 않은 URL 이거나 customerKey 가 없습니다.'})
        if path == '/authorize/choose':
            kind = q.get('kind')
            if kind == 'cancel':
                return self.redirect(self.append_query(fail, {'code': 'PAY_PROCESS_CANCELED', 'message': '사용자가 취소했습니다.'}))
            prefix = next((p for p, k in CARD_PREFIX.items() if k == kind), None)
            if not prefix:
                return self.send(400, {'code': 'INVALID_REQUEST', 'message': '알 수 없는 kind 입니다.'})
            return self.redirect(self.append_query(ok, {'authKey': prefix + uuid.uuid4().hex, 'customerKey': q['customerKey']}))
        if path != '/authorize':
            return self.send(404, {'code': 'NOT_FOUND', 'message': '없는 경로입니다.'})
        base = {k: q[k] for k in ('customerKey', 'successUrl', 'failUrl')}
        labels = [('approve', '승인되는 카드'), ('decline', '거절되는 카드'), ('noresponse', '응답 없는 카드'),
                  ('issuefail', '등록 실패 카드'), ('cancel', '취소')]
        links = ''.join('<p><a href="/authorize/choose?%s">%s</a></p>' % (html.escape(urlencode(dict(base, kind=k))), t)
                        for k, t in labels)
        page = ('<!doctype html><meta charset="utf-8"><title>fake PG 카드 인증</title>'
                '<h1>fake PG 카드 인증 (실험용)</h1>' + links).encode()
        self.rec['result'] = 200
        self.send_response(200)
        self.send_header('Content-Type', 'text/html; charset=utf-8')
        self.send_header('Content-Length', str(len(page)))
        self.end_headers()
        self.wfile.write(page)

    # ---- 장애 주입·관측 ----
    def admin(self, method, path, q):
        pg = self.pg
        self.rec['op'] = 'admin'
        self.rec['path'] = path
        body = self.read_body() if method == 'POST' else {}
        if body is None:
            return self.send(400, {'code': 'INVALID_REQUEST', 'message': '본문이 JSON 객체가 아닙니다.'})
        s = self.send
        if (method, path) == ('GET', '/_admin/health'):
            return s(200, {'status': 'ok'})
        if (method, path) == ('POST', '/_admin/reset'):
            pg.reset()
            return s(200, {'status': 'reset'})
        if path == '/_admin/faults':
            if method == 'GET':
                with pg.mem:
                    return s(200, list(pg.faults))
            if method == 'DELETE':
                with pg.mem:
                    pg.faults.clear()
                return s(200, {'status': 'cleared'})
            return self.add_fault(body)
        mt = re.match(r'^/_admin/barriers/([^/]+)/release$', path)
        if method == 'POST' and mt:
            pg.barrier(unquote(mt.group(1)))['event'].set()
            return s(200, {'status': 'released'})
        if (method, path) == ('GET', '/_admin/barriers'):
            with pg.mem:
                return s(200, {n: {'waiting': b['waiting'], 'released': b['event'].is_set()} for n, b in pg.barriers.items()})
        if (method, path) == ('GET', '/_admin/ledger'):
            return s(200, self.ledger(q.get('merchantId')))
        mt = re.match(r'^/_admin/ledger/orders/([^/]+)$', path)
        if method == 'GET' and mt:
            return s(200, self.ledger(q.get('merchantId'), unquote(mt.group(1))))
        if (method, path) == ('POST', '/_admin/external-cancel'):
            with pg.tx() as c:
                status, resp, _ = do_cancel(c, body.get('merchantId'), body.get('paymentKey'),
                                            body.get('reason') or 'external', pg.now())
            return s(status, resp)
        if (method, path) == ('POST', '/_admin/clock'):
            try:
                pg.offset = float(body['offsetSeconds'])
            except (KeyError, TypeError, ValueError):
                return s(400, {'code': 'INVALID_REQUEST', 'message': 'offsetSeconds 가 필요합니다.'})
            return s(200, {'offsetSeconds': pg.offset})
        if (method, path) == ('POST', '/_admin/backdate'):
            try:
                at = norm_ts(body['transactionAt'])
            except (KeyError, ValueError):
                return s(400, {'code': 'INVALID_REQUEST', 'message': 'transactionAt(ISO) 이 필요합니다.'})
            with pg.tx() as c:
                n = c.execute('UPDATE transactions SET transaction_at=? WHERE merchant_id=? AND transaction_key=?',
                              (at, body.get('merchantId'), body.get('transactionKey'))).rowcount
            return s(200, {'transactionAt': at}) if n else s(404, {'code': 'NOT_FOUND', 'message': '없는 거래입니다.'})
        return s(404, {'code': 'NOT_FOUND', 'message': '없는 경로입니다.'})

    def add_fault(self, b):
        pg = self.pg
        match = b.get('match') or {}
        try:
            times, delay = int(b.get('times', 1)), int(b.get('delayMs', 0))
            ok = (b.get('op') in OPS and b.get('mode') in MODES and isinstance(match, dict) and times >= 1 and delay >= 0
                  and set(match) <= {'orderId', 'paymentKey', 'billingKey'}
                  and (b['mode'] != 'HOLD_AFTER_EFFECT' or b.get('barrier')))
        except (TypeError, ValueError):
            ok = False
        if not ok:
            return self.send(400, {'code': 'INVALID_REQUEST', 'message': 'op/mode/match/times/delayMs/barrier 를 확인하세요.'})
        with pg.mem:
            pg.fault_seq += 1
            f = {'id': pg.fault_seq, 'op': b['op'], 'match': match, 'mode': b['mode'], 'times': times,
                 'delayMs': delay, 'barrier': b.get('barrier')}
            pg.faults.append(f)
        if f['barrier']:
            pg.barrier(f['barrier'])
        self.send(200, f)

    def ledger(self, mid, order_id=None):
        pg = self.pg
        mw, ma = ('merchant_id=?', [mid]) if mid else ('1=1', [])
        ow, oa = ('AND order_id=?', [order_id]) if order_id else ('', [])
        http = {op: 0 for op in ('issue', 'charge', 'cancel', 'find', 'transactions')}
        for r in pg.q('SELECT op, COUNT(*) FROM http_log WHERE %s %s GROUP BY op' % (mw, ow), ma + oa):
            http[r[0]] = r[1]
        count = lambda t, st: pg.q('SELECT COUNT(*) FROM transactions WHERE %s %s AND status=?' % (mw, ow), ma + oa + [st])[0][0]
        effects = {'approvals': count('t', 'DONE'), 'cancels': count('t', 'CANCELED')}
        if order_id:
            p = pg.q('SELECT status FROM payments WHERE %s AND order_id=?' % mw, ma + [order_id])
            return {'orderId': order_id, 'httpRequests': http, 'effects': effects, 'status': p[0][0] if p else None}
        effects = {'billingKeysIssued': pg.q('SELECT COUNT(*) FROM billing_keys WHERE ' + mw, ma)[0][0], **effects}
        payments = [{'orderId': r['order_id'], 'paymentKey': r['payment_key'], 'status': r['status'],
                     'amount': r['amount'], 'approvedAt': r['approved_at']}
                    for r in pg.q('SELECT * FROM payments WHERE %s ORDER BY approved_at, payment_key' % mw, ma)]
        replays = pg.q('SELECT COUNT(*) FROM http_log WHERE %s AND replay=1' % mw, ma)[0][0]
        return {'httpRequests': http, 'effects': effects, 'payments': payments, 'idempotencyReplays': replays}


class Server(ThreadingHTTPServer):
    daemon_threads = True
    request_queue_size = 128


def main():
    ap = argparse.ArgumentParser(description='결제 장애 실험용 fake PG')
    ap.add_argument('--host', default='127.0.0.1')
    ap.add_argument('--port', type=int, default=18080)
    ap.add_argument('--db', default='./fake-pg.sqlite3')
    ap.add_argument('--merchant', action='append', help='SECRET=MERCHANT_ID (반복 가능)')
    ap.add_argument('--allowed-redirect-prefix', action='append', dest='allowed')
    a = ap.parse_args()
    merchants = dict(x.split('=', 1) for x in (a.merchant or ['test_sk_fake_a=FAKE_MID_A']))
    Handler.pg = Pg(a.db, merchants, a.allowed or ['http://localhost'])
    srv = Server((a.host, a.port), Handler)
    print(json.dumps({'event': 'listening', 'host': a.host, 'port': a.port, 'merchants': sorted(merchants.values())}), flush=True)
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == '__main__':
    main()
