#!/usr/bin/env python3
"""本地「自定义 OpenAI 兼容服务」Mock（个人 Key 验证用，D-168）。

只做三件事，够用来证明「请求确实带着用户自己的 baseUrl + Key 打到了这里」：
  GET  /v1/models            列出两个假模型
  POST /v1/chat/completions  支持 stream / 非 stream
  POST /v1/embeddings        返回固定 1536 维向量（与 MemoryVectorizer.DIMENSIONS 一致）

每个请求都往 /tmp/custom_key_mock.log 追加一行：path | model | Authorization，
端到端脚本靠它断言「个人 Key 真的被用上了」。

用法：python3 custom_key_mock.py [port]
"""
import json
import sys
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

PORT = int(sys.argv[1]) if len(sys.argv) > 1 else 19011
LOG = "/tmp/custom_key_mock.log"
DIM = 1536


def log(line: str) -> None:
    with open(LOG, "a", encoding="utf-8") as fh:
        fh.write(line + "\n")


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def _json(self, payload, status=200):
        body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _read_json(self):
        length = int(self.headers.get("Content-Length") or 0)
        raw = self.rfile.read(length) if length else b"{}"
        try:
            return json.loads(raw.decode("utf-8") or "{}")
        except Exception:
            return {}

    def do_GET(self):
        if self.path.rstrip("/").endswith("/v1/models") or self.path.rstrip("/") == "/models":
            log("GET %s | - | %s" % (self.path, self.headers.get("Authorization", "-")))
            self._json({"object": "list", "data": [
                {"id": "mock-gpt", "object": "model", "owned_by": "mock"},
                {"id": "mock-embed", "object": "model", "owned_by": "mock"},
            ]})
            return
        if self.path.rstrip("/") == "/_stats":
            self._json({"ok": True})
            return
        self._json({"error": {"message": "not found"}}, 404)

    def do_POST(self):
        body = self._read_json()
        auth = self.headers.get("Authorization", "-")
        model = body.get("model", "-")
        path = self.path
        log("POST %s | %s | %s" % (path, model, auth))

        if path.rstrip("/").endswith("/chat/completions"):
            stream = bool(body.get("stream"))
            if stream:
                self.send_response(200)
                self.send_header("Content-Type", "text/event-stream")
                self.send_header("Cache-Control", "no-cache")
                self.send_header("Connection", "keep-alive")
                self.end_headers()
                for piece in ["你好", "，", "这是", "个人 Key 的回答"]:
                    chunk = {"id": "chatcmpl-mock", "object": "chat.completion.chunk",
                             "created": int(time.time()), "model": model,
                             "choices": [{"index": 0, "delta": {"content": piece}, "finish_reason": None}]}
                    self.wfile.write(("data: " + json.dumps(chunk, ensure_ascii=False) + "\n\n").encode("utf-8"))
                    self.wfile.flush()
                done = {"id": "chatcmpl-mock", "object": "chat.completion.chunk",
                        "created": int(time.time()), "model": model,
                        "choices": [{"index": 0, "delta": {}, "finish_reason": "stop"}],
                        "usage": {"prompt_tokens": 12, "completion_tokens": 8, "total_tokens": 20}}
                self.wfile.write(("data: " + json.dumps(done, ensure_ascii=False) + "\n\n").encode("utf-8"))
                self.wfile.write(b"data: [DONE]\n\n")
                self.wfile.flush()
                return
            self._json({
                "id": "chatcmpl-mock", "object": "chat.completion", "created": int(time.time()), "model": model,
                "choices": [{"index": 0, "message": {"role": "assistant", "content": "这是个人 Key 的回答"},
                             "finish_reason": "stop"}],
                "usage": {"prompt_tokens": 12, "completion_tokens": 8, "total_tokens": 20},
            })
            return

        if path.rstrip("/").endswith("/embeddings"):
            inputs = body.get("input")
            n = len(inputs) if isinstance(inputs, list) else 1
            vec = [0.001] * DIM
            self._json({"object": "list", "model": model,
                        "data": [{"object": "embedding", "index": i, "embedding": vec} for i in range(n)],
                        "usage": {"prompt_tokens": 5, "total_tokens": 5}})
            return

        self._json({"error": {"message": "unsupported path " + path}}, 404)

    def log_message(self, *args):
        pass


if __name__ == "__main__":
    open(LOG, "w", encoding="utf-8").close()
    print("custom_key_mock listening on %d" % PORT, flush=True)
    ThreadingHTTPServer(("127.0.0.1", PORT), Handler).serve_forever()
