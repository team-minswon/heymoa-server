"""fake_pg.py 검증: 서버를 임시 포트·임시 DB 의 별도 프로세스로 띄워 실제 HTTP 로 확인합니다."""
import base64
import http.client
import json
import os
import socket
import subprocess
import sys
import tempfile
import threading
import time
import unittest
import urllib.error
import urllib.request
import uuid
from urllib.parse import urlsplit

HERE = os.path.dirname(os.path.abspath(__file__))
SK_A, SK_B = 'sk_a', 'sk_b'
MID_A, MID_B = 'MID_A', 'MID_B'


def free_port():
    with socket.socket() as s:
        s.bind(('127.0.0.1', 0))
        return s.getsockname()[1]


class Server:
    def __init__(self, db):
        self.db, self.port, self.proc = db, free_port(), None

    def start(self):
        self.proc = subprocess.Popen(
            [sys.executable, os.path.join(HERE, 'fake_pg.py'), '--port', str(self.port), '--db', self.db,
             '--merchant', SK_A + '=' + MID_A, '--merchant', SK_B + '=' + MID_B],
            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        for _ in range(100):
            try:
                if self.call('GET', '/_admin/health')[0] == 200:
                    return
            except OSError:
                time.sleep(0.05)
        raise RuntimeError('서버가 뜨지 않았습니다')

    def stop(self):
        self.proc.kill()
        self.proc.wait()

    def call(self, method, path, body=None, sk=None, idem=None, timeout=10):
        headers = {'Content-Type': 'application/json'}
        if sk:
            headers['Authorization'] = 'Basic ' + base64.b64encode((sk + ':').encode()).decode()
        if idem:
            headers['Idempotency-Key'] = idem
        data = json.dumps(body).encode() if body is not None else None
        req = urllib.request.Request('http://127.0.0.1:%d%s' % (self.port, path), data=data, method=method, headers=headers)
        try:
            with urllib.request.urlopen(req, timeout=timeout) as r:
                return r.status, json.loads(r.read())
        except urllib.error.HTTPError as e:
            with e:
                return e.code, json.loads(e.read())


def uid():
    return uuid.uuid4().hex[:10]


class Base(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        cls.srv = Server(os.path.join(cls.tmp.name, 't.sqlite3'))
        cls.srv.start()

    @classmethod
    def tearDownClass(cls):
        cls.srv.stop()
        cls.tmp.cleanup()

    def setUp(self):
        self.srv.call('POST', '/_admin/reset', {})

    def card(self, kind='approve', sk=SK_A, customer='cust1'):
        st, b = self.srv.call('POST', '/v1/billing/authorizations/issue',
                              {'authKey': 'fake-auth-%s-%s' % (kind, uid()), 'customerKey': customer}, sk=sk)
        self.assertEqual(st, 200, b)
        return b['billingKey']

    def charge(self, bk, order, idem=None, amount=1000, customer='cust1', sk=SK_A, timeout=10):
        return self.srv.call('POST', '/v1/billing/' + bk, {'customerKey': customer, 'amount': amount, 'orderId': order,
                                                          'orderName': 'n'}, sk=sk, idem=idem, timeout=timeout)

    def ledger(self, mid=MID_A):
        return self.srv.call('GET', '/_admin/ledger?merchantId=' + mid)[1]

    def fault(self, **kw):
        self.assertEqual(self.srv.call('POST', '/_admin/faults', kw)[0], 200)


class PgTest(Base):
    def test_01_normal_flow(self):
        bk, order = self.card(), 'o-' + uid()
        st, pay = self.charge(bk, order)
        self.assertEqual((st, pay['status'], pay['totalAmount']), (200, 'DONE', 1000))
        st, by_order = self.srv.call('GET', '/v1/payments/orders/' + order, sk=SK_A)
        st2, by_key = self.srv.call('GET', '/v1/payments/' + pay['paymentKey'], sk=SK_A)
        self.assertEqual((st, st2, by_order['status'], by_key['orderId']), (200, 200, 'DONE', order))
        st, c = self.srv.call('POST', '/v1/payments/%s/cancel' % pay['paymentKey'], {'cancelReason': 'x'}, sk=SK_A)
        self.assertEqual((st, c['status'], len(c['cancels'])), (200, 'CANCELED', 1))
        st, c = self.srv.call('POST', '/v1/payments/%s/cancel' % pay['paymentKey'], {'cancelReason': 'x'}, sk=SK_A)
        self.assertEqual((st, c['code']), (409, 'ALREADY_CANCELED_PAYMENT'))
        self.assertEqual(self.srv.call('GET', '/v1/payments/nope', sk=SK_A)[1]['code'], 'NOT_FOUND_PAYMENT')
        st, d = self.charge(bk, order)
        self.assertEqual((st, d['code']), (409, 'DUPLICATED_ORDER_ID'))
        self.assertEqual(self.charge(bk, 'o-' + uid(), customer='other')[0], 400)
        e = self.ledger()['effects']
        self.assertEqual((e['approvals'], e['cancels'], e['billingKeysIssued']), (1, 1, 1))

    def test_13_delete_billing_key_keeps_payments(self):
        bk, order = self.card(), 'o-' + uid()
        self.assertEqual(self.charge(bk, order)[0], 200)
        st, body = self.srv.call('DELETE', '/v1/billing/' + bk, sk=SK_A)
        self.assertEqual((st, body), (200, {}))
        st, again = self.srv.call('DELETE', '/v1/billing/' + bk, sk=SK_A)
        self.assertEqual((st, again['code']), (404, 'NOT_FOUND_BILLING_KEY'))
        self.assertEqual(self.charge(bk, 'o-' + uid())[1]['code'], 'NOT_FOUND_BILLING_KEY')
        self.assertEqual(self.srv.call('GET', '/v1/payments/orders/' + order, sk=SK_A)[0], 200)

    def test_02_same_idem_key_one_effect(self):
        bk, order, k = self.card(), 'o-' + uid(), 'k-' + uid()
        a, b = self.charge(bk, order, k), self.charge(bk, order, k)
        self.assertEqual(a, b)
        led = self.ledger()
        self.assertEqual((led['effects']['approvals'], led['httpRequests']['charge'], led['idempotencyReplays']), (1, 2, 1))

    def test_03_drop_response_then_replay(self):
        bk, order, k = self.card(), 'o-' + uid(), 'k-' + uid()
        self.fault(op='charge', match={'orderId': order}, mode='DROP_RESPONSE_AFTER_EFFECT')
        with self.assertRaises(OSError):
            self.charge(bk, order, k)
        st, found = self.srv.call('GET', '/v1/payments/orders/' + order, sk=SK_A)
        self.assertEqual((st, found['status']), (200, 'DONE'))
        st, again = self.charge(bk, order, k)
        self.assertEqual((st, again['paymentKey']), (200, found['paymentKey']))
        self.assertEqual(self.ledger()['effects']['approvals'], 1)

    def test_04_same_key_different_body(self):
        bk, k = self.card(), 'k-' + uid()
        self.assertEqual(self.charge(bk, 'o-' + uid(), k)[0], 200)
        st, b = self.charge(bk, 'o-' + uid(), k)
        self.assertEqual((st, b['code']), (422, 'IDEMPOTENT_REQUEST_BODY_MISMATCH'))

    def test_05_decline_no_effect(self):
        bk = self.card('decline')
        st, b = self.charge(bk, 'o-' + uid())
        self.assertEqual((st, b['code']), (403, 'REJECT_CARD_PAYMENT'))
        self.assertEqual(self.ledger()['effects']['approvals'], 0)
        self.assertEqual(self.srv.call('POST', '/v1/billing/authorizations/issue',
                                       {'authKey': 'fake-auth-issuefail-' + uid(), 'customerKey': 'c'}, sk=SK_A)[0], 400)

    def test_06_noresponse_card(self):
        bk, order = self.card('noresponse'), 'o-' + uid()
        with self.assertRaises(OSError):  # 연결 종료(타임아웃과 같은 클라이언트 관점)
            self.charge(bk, order, timeout=2)
        self.assertEqual(self.ledger()['effects']['approvals'], 1)
        self.assertEqual(self.srv.call('GET', '/v1/payments/orders/' + order, sk=SK_A)[1]['status'], 'DONE')

    def test_07_concurrent_same_key(self):
        bk, order, k = self.card(), 'o-' + uid(), 'k-' + uid()
        out = []
        ts = [threading.Thread(target=lambda: out.append(self.charge(bk, order, k))) for _ in range(20)]
        [t.start() for t in ts]
        [t.join() for t in ts]
        self.assertEqual(len(out), 20)
        self.assertTrue(all(o == out[0] and o[0] == 200 for o in out), out)
        self.assertEqual(self.ledger()['effects']['approvals'], 1)

    def test_08_restart_keeps_ledger(self):
        bk, order, k = self.card(), 'o-' + uid(), 'k-' + uid()
        first = self.charge(bk, order, k)
        self.srv.stop()
        self.srv.start()
        self.assertEqual(self.ledger()['effects']['approvals'], 1)
        self.assertEqual(self.charge(bk, order, k), first)  # 멱등 레코드도 유지
        self.assertEqual(self.ledger()['effects']['approvals'], 1)

    def test_09_hold_barrier(self):
        bk, order = self.card(), 'o-' + uid()
        self.fault(op='charge', match={'orderId': order}, mode='HOLD_AFTER_EFFECT', barrier='b1')
        out = []
        t = threading.Thread(target=lambda: out.append(self.charge(bk, order)))
        t.start()
        for _ in range(100):
            if self.srv.call('GET', '/_admin/barriers')[1].get('b1', {}).get('waiting') == 1:
                break
            time.sleep(0.05)
        self.assertEqual(self.srv.call('GET', '/_admin/barriers')[1]['b1']['waiting'], 1)
        self.assertEqual(self.ledger()['effects']['approvals'], 1)  # 응답 보류 중에도 효과는 있음
        self.assertEqual(out, [])
        self.srv.call('POST', '/_admin/barriers/b1/release', {})
        t.join(10)
        self.assertEqual(out[0][0], 200)

    def pages(self, sk=SK_A, limit=1):
        keys, after = [], None
        while True:
            st, rows = self.srv.call('GET', '/v1/transactions?limit=%d%s' % (limit, '&startingAfter=' + after if after else ''), sk=sk)
            self.assertEqual(st, 200)
            if not rows:
                return keys
            keys += [r['transactionKey'] for r in rows]
            after = rows[-1]['transactionKey']

    def test_10_transactions_paging(self):
        bk = self.card()
        pays = [self.charge(bk, 'o-' + uid())[1] for _ in range(3)]
        before = self.pages()
        self.assertEqual(len(before), 3)
        st, c = self.srv.call('POST', '/_admin/external-cancel',
                              {'merchantId': MID_A, 'paymentKey': pays[0]['paymentKey'], 'reason': 'admin'})
        self.assertEqual((st, c['status']), (200, 'CANCELED'))
        _, rows = self.srv.call('GET', '/v1/transactions', sk=SK_A)
        self.assertEqual([r['status'] for r in rows].count('CANCELED'), 1)
        self.assertEqual(self.pages(), [r['transactionKey'] for r in rows])
        self.assertEqual(self.srv.call('GET', '/v1/transactions?startDate=2999-01-01T00:00:00Z', sk=SK_A)[1], [])
        self.assertEqual(self.srv.call('GET', '/v1/transactions?startingAfter=nope', sk=SK_A)[0], 400)
        # 이미 지난 cursor 앞으로 끼워 넣은 기록
        cursor = rows[-1]['transactionKey']
        late = self.charge(bk, 'o-' + uid())[1]
        late_key = [r for r in self.srv.call('GET', '/v1/transactions', sk=SK_A)[1] if r['paymentKey'] == late['paymentKey']][0]['transactionKey']
        st, _ = self.srv.call('POST', '/_admin/backdate', {'merchantId': MID_A, 'transactionKey': late_key,
                                                           'transactionAt': '2000-01-01T00:00:00Z'})
        self.assertEqual(st, 200)
        self.assertEqual(self.srv.call('GET', '/v1/transactions?startingAfter=' + cursor, sk=SK_A)[1], [])
        self.assertIn(late_key, self.pages())

    def test_11_merchant_isolation(self):
        bk, order = self.card(), 'o-' + uid()
        st, pay = self.charge(bk, order)
        self.assertEqual(self.srv.call('GET', '/v1/payments/orders/' + order, sk=SK_B)[0], 404)
        self.assertEqual(self.srv.call('GET', '/v1/payments/' + pay['paymentKey'], sk=SK_B)[0], 404)
        self.assertEqual(self.srv.call('POST', '/v1/payments/%s/cancel' % pay['paymentKey'], {'cancelReason': 'x'}, sk=SK_B)[0], 404)
        self.assertEqual(self.charge(bk, 'o-' + uid(), sk=SK_B)[0], 404)
        self.assertEqual(self.srv.call('GET', '/v1/payments/' + pay['paymentKey'], sk='sk_unknown')[0], 401)
        self.assertEqual(self.pages(sk=SK_B), [])

    def test_12_authorize_page(self):
        ok, fail = 'http://localhost:3000/ok?a=1', 'http://localhost:3000/fail'
        qs = 'customerKey=c1&successUrl=%s&failUrl=%s' % (ok.replace('?', '%3F').replace('=', '%3D'), fail)

        def get(path):
            c = http.client.HTTPConnection('127.0.0.1', self.srv.port, timeout=5)
            c.request('GET', path)
            r = c.getresponse()
            return r.status, r.getheader('Location'), r.read().decode()

        st, _, page = get('/authorize?' + qs)
        self.assertEqual(st, 200)
        self.assertIn('승인되는 카드', page)
        st, loc, _ = get('/authorize/choose?kind=approve&' + qs)
        u = urlsplit(loc)
        self.assertEqual((st, u.netloc, u.path), (302, 'localhost:3000', '/ok'))
        self.assertTrue(u.query.startswith('a=1&authKey=fake-auth-approve-'), u.query)
        self.assertIn('customerKey=c1', u.query)
        st, loc, _ = get('/authorize/choose?kind=cancel&' + qs)
        self.assertEqual(st, 302)
        self.assertIn('code=PAY_PROCESS_CANCELED', loc)
        self.assertTrue(loc.startswith(fail + '?'))
        for bad in ('http://evil.example.com/x', 'http://localhost.evil.com/x'):
            self.assertEqual(get('/authorize?customerKey=c1&successUrl=%s&failUrl=%s' % (bad, fail))[0], 400)
        authkey = [p for p in u.query.split('&') if p.startswith('authKey=')][0][8:]
        self.assertEqual(self.srv.call('POST', '/v1/billing/authorizations/issue', {'authKey': authkey, 'customerKey': 'c1'}, sk=SK_A)[0], 200)
        self.assertEqual(self.srv.call('POST', '/v1/billing/authorizations/issue', {'authKey': authkey, 'customerKey': 'c1'}, sk=SK_A)[0], 400)


if __name__ == '__main__':
    unittest.main()
