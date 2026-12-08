#!/usr/bin/env python3
"""本地支付渠道 Mock（D-160 演示/自测用，绝不用于生产）。

模拟微信支付 APIv3 与支付宝开放平台的「下单」与「回调」两侧，让
PaymentOrderService 的完整链路（下单 → 渠道回调 → 验签 → 激活订阅）可以在
本机无外网、无真实商户号的情况下被真实跑通。

用法：
  python3 payment_mock.py --channel wechat --port 19001 \
      --platform-key /tmp/pp/platform_priv.pem --apiv3-key <32字节hex> \
      --notify-url http://127.0.0.1:18103/api/v1/payments/notify/wechat

  python3 payment_mock.py --channel alipay --port 19002 \
      --alipay-key /tmp/pp/alipay_priv.pem \
      --notify-url http://127.0.0.1:18103/api/v1/payments/notify/alipay

接口：
  POST /v3/pay/transactions/native   微信下单（返回 code_url）
  POST /gateway.do                   支付宝下单（method=alipay.trade.precreate，返回 qr_code）
  POST /_mock/pay                    body: {"out_trade_no": "...", "amount_cents": 123}
                                     构造一份真实的签名回调，POST 到 notify-url，返回上游应答
"""
import argparse
import base64
import json
import os
import secrets
import string
import time
import urllib.parse
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import padding
from cryptography.hazmat.primitives.ciphers.aead import AESGCM


def load_key(path):
    with open(path, "rb") as f:
        return serialization.load_pem_private_key(f.read(), password=None)


def rsa_sign(key, content: str) -> str:
    sig = key.sign(content.encode("utf-8"), padding.PKCS1v15(), hashes.SHA256())
    return base64.b64encode(sig).decode("ascii")


def alipay_sign_content(params: dict) -> str:
    parts = []
    for k in sorted(params):
        v = params[k]
        if v is None or v == "" or k in ("sign", "sign_type"):
            continue
        parts.append(f"{k}={v}")
    return "&".join(parts)


class Handler(BaseHTTPRequestHandler):
    args = None

    def log_message(self, fmt, *a):  # 安静
        pass

    def _read(self):
        n = int(self.headers.get("Content-Length") or 0)
        return self.rfile.read(n) if n else b""

    def _json(self, obj, status=200):
        data = json.dumps(obj, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def _text(self, text, status=200):
        data = text.encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "text/plain")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_POST(self):
        body = self._read()
        if self.path.startswith("/v3/pay/transactions/native"):
            req = json.loads(body or b"{}")
            order_no = req.get("out_trade_no", "UNKNOWN")
            return self._json({"code_url": "weixin://wxpay/bizpayurl?pr=MOCK" + order_no})
        if self.path.startswith("/gateway.do"):
            return self._json({"alipay_trade_precreate_response": {
                "code": "10000", "msg": "Success",
                "qr_code": "https://mock.alipay/qr/" + secrets.token_hex(6)}})
        if self.path.startswith("/_mock/pay"):
            return self._mock_pay(json.loads(body or b"{}"))
        return self._text("not found", 404)

    def _mock_pay(self, data):
        order_no = data["out_trade_no"]
        cents = int(data["amount_cents"])
        if self.args.channel == "wechat":
            tx = json.dumps({
                "trade_state": "SUCCESS",
                "out_trade_no": order_no,
                "transaction_id": "MOCKWX" + secrets.token_hex(6),
                "amount": {"total": cents, "currency": "CNY"},
            }, ensure_ascii=False)
            nonce = "".join(secrets.choice(string.ascii_letters + string.digits) for _ in range(12))
            aad = "transaction"
            key = self.args.apiv3_key.encode("utf-8")
            ct = AESGCM(key).encrypt(nonce.encode(), tx.encode(), aad.encode())
            notify_body = json.dumps({
                "id": "EV-" + secrets.token_hex(8),
                "event_type": "TRANSACTION.SUCCESS",
                "resource": {
                    "algorithm": "AEAD_AES_256_GCM",
                    "ciphertext": base64.b64encode(ct).decode(),
                    "nonce": nonce,
                    "associated_data": aad,
                },
            }, ensure_ascii=False)
            ts = str(int(time.time()))
            sign_nonce = secrets.token_hex(8)
            message = f"{ts}\n{sign_nonce}\n{notify_body}\n"
            signature = rsa_sign(self.args.platform_key, message)
            headers = {
                "Content-Type": "application/json",
                "Wechatpay-Timestamp": ts,
                "Wechatpay-Nonce": sign_nonce,
                "Wechatpay-Signature": signature,
                "Wechatpay-Serial": "MOCK-SERIAL",
            }
            return self._post_notify(self.args.notify_url, notify_body.encode(), headers)
        else:
            params = {
                "app_id": "MOCK-APP",
                "out_trade_no": order_no,
                "trade_no": "MOCKALI" + secrets.token_hex(6),
                "trade_status": "TRADE_SUCCESS",
                "total_amount": f"{cents / 100:.2f}",
                "gmt_payment": time.strftime("%Y-%m-%d %H:%M:%S"),
                "notify_type": "trade_status_sync",
            }
            content = alipay_sign_content(params)
            params["sign"] = rsa_sign(self.args.alipay_key, content)
            params["sign_type"] = "RSA2"
            form = urllib.parse.urlencode(params)
            headers = {"Content-Type": "application/x-www-form-urlencoded;charset=utf-8"}
            return self._post_notify(self.args.notify_url, form.encode(), headers)

    def _post_notify(self, url, payload, headers):
        req = urllib.request.Request(url, data=payload, headers=headers, method="POST")
        try:
            with urllib.request.urlopen(req, timeout=10) as resp:
                text = resp.read().decode("utf-8", "replace")
                return self._json({"upstream_status": resp.status, "upstream_body": text})
        except urllib.error.HTTPError as e:
            text = e.read().decode("utf-8", "replace")
            return self._json({"upstream_status": e.code, "upstream_body": text}, status=200)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--channel", required=True, choices=["wechat", "alipay"])
    ap.add_argument("--port", type=int, required=True)
    ap.add_argument("--notify-url", required=True)
    ap.add_argument("--platform-key", help="微信平台私钥 PEM（用于给回调签名）")
    ap.add_argument("--apiv3-key", help="微信 APIv3 密钥（32 字节 ASCII）")
    ap.add_argument("--alipay-key", help="支付宝商户私钥 PEM（用于给回调签名）")
    args = ap.parse_args()
    if args.channel == "wechat":
        args.platform_key = load_key(args.platform_key)
        if len(args.apiv3_key.encode("utf-8")) != 32:
            raise SystemExit("--apiv3-key 必须是 32 字节 ASCII 字符串")
    else:
        args.alipay_key = load_key(args.alipay_key)
    Handler.args = args
    srv = ThreadingHTTPServer(("127.0.0.1", args.port), Handler)
    print(f"payment_mock [{args.channel}] listening on 127.0.0.1:{args.port}", flush=True)
    srv.serve_forever()


if __name__ == "__main__":
    main()
