#!/usr/bin/env python3
"""极简 SMTP sink（测试用）：接收邮件并落成 .eml 文件，不转发、不投递。

为什么需要它：本机没有任何 SMTP 服务，Python 3.12 又移除了标准库 smtpd，
而 R-OPS-02 的真实 SMTP 实现必须「真跑一次」才算验证（AGENTS.md 禁令 4/5）。
用 60 行 socket 协议实现一个只收不发的服务端，足以把 SmtpMailSender 端到端跑通。

用法：
    python3 smtp_sink.py --port 2525 --dir /tmp/smtp_sink
每次连接/每封信都会打印一行，便于脚本断言。

协议覆盖：220 greeting / EHLO|HELO / MAIL / RCPT / DATA ... "." / RSET / NOOP / QUIT。
刻意不宣告 STARTTLS 与 AUTH：测试时以 starttls=false、无账号连接，避免证书与认证分支干扰。
"""
import argparse
import os
import socketserver
import threading
import time


class SinkState:
    def __init__(self, out_dir):
        self.out_dir = out_dir
        self.count = 0
        self.lock = threading.Lock()
        os.makedirs(out_dir, exist_ok=True)

    def next_path(self):
        with self.lock:
            self.count += 1
            return os.path.join(self.out_dir, f"msg-{self.count:03d}.eml")


class Handler(socketserver.StreamRequestHandler):
    timeout = 20

    def _send(self, line):
        self.wfile.write((line + "\r\n").encode("utf-8"))
        self.wfile.flush()

    def handle(self):
        state = self.server.state
        self._send("220 diewei-smtp-sink ESMTP ready")
        while True:
            raw = self.rfile.readline()
            if not raw:
                return
            line = raw.decode("utf-8", "replace").rstrip("\r\n")
            upper = line.upper()
            if upper.startswith("EHLO"):
                # 多行响应：除最后一行外都是 250-，最后一行 250<space>
                self._send("250-diewei-smtp-sink")
                self._send("250-SIZE 10485760")
                self._send("250 8BITMIME")
            elif upper.startswith("HELO"):
                self._send("250 diewei-smtp-sink")
            elif upper.startswith("MAIL FROM"):
                self._send("250 2.1.0 Ok")
            elif upper.startswith("RCPT TO"):
                self._send("250 2.1.5 Ok")
            elif upper == "DATA":
                self._send("354 End data with <CR><LF>.<CR><LF>")
                chunks = []
                while True:
                    dl = self.rfile.readline()
                    if not dl:
                        break
                    if dl in (b".\r\n", b".\n"):
                        break
                    if dl.startswith(b".."):
                        dl = dl[1:]  # dot-unstuffing
                    chunks.append(dl)
                body = b"".join(chunks)
                path = state.next_path()
                with open(path, "wb") as fh:
                    fh.write(body)
                print(f"[sink] received message -> {path} ({len(body)} bytes)", flush=True)
                self._send("250 2.0.0 Ok: queued")
            elif upper == "RSET":
                self._send("250 2.0.0 Ok")
            elif upper == "NOOP":
                self._send("250 2.0.0 Ok")
            elif upper == "QUIT":
                self._send("221 2.0.0 Bye")
                return
            else:
                # 未实现的命令一律接受，避免客户端卡住
                self._send("250 2.0.0 Ok")


class Server(socketserver.ThreadingTCPServer):
    allow_reuse_address = True
    daemon_threads = True


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--host", default="127.0.0.1")
    ap.add_argument("--port", type=int, default=2525)
    ap.add_argument("--dir", default="/tmp/smtp_sink")
    args = ap.parse_args()

    server = Server((args.host, args.port), Handler)
    server.state = SinkState(args.dir)
    print(f"[sink] listening on {args.host}:{args.port}, out={args.dir}", flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()
        print(f"[sink] stopped, total={server.state.count}", flush=True)
        time.sleep(0.05)


if __name__ == "__main__":
    main()
