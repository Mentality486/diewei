#!/usr/bin/env python3
"""把 docs/06-ui-prototype/ 下的静态 HTML 原型逐页整页截图。

为什么用 CDP 而不是 `--screenshot`：Edge 的 `--screenshot` 只截视口，
而原型是「一排排手机外框并排」的长页面，需要先量出整页高度再按整页截。
这里的做法是 setDeviceMetricsOverride 把视口撑到整页大小，再 captureBeyondViewport。

为什么要自己算高度：静态页没有 JS 撑高度，`scrollHeight` 就是真实内容高度，
加 10px 兜边避免最后一屏的说明文字被裁掉。
"""
import base64
import json
import os
import sys
import time

import websocket

CDP = "http://127.0.0.1:9222"
PORT = 8031

PAGES = [
    ("index.html", "00-index"),
    ("proto-1-onboard.html", "01-onboard"),
    ("proto-2-chat.html", "02-chat"),
    ("proto-3-growth.html", "03-growth"),
    ("proto-4-account.html", "04-account"),
]


def http_json(path):
    import urllib.request

    with urllib.request.urlopen(CDP + path, timeout=15) as r:
        return json.load(r)


class Page:
    def __init__(self):
        targets = [t for t in http_json("/json/list") if t["type"] == "page"]
        if not targets:
            raise SystemExit("没有可用的 page target；无头 Edge 没起来？")
        self.ws = websocket.create_connection(
            targets[0]["webSocketDebuggerUrl"], timeout=60
        )
        self.i = 0

    def send(self, method, **params):
        self.i += 1
        self.ws.send(json.dumps({"id": self.i, "method": method, "params": params}))
        while True:
            m = json.loads(self.ws.recv())
            if m.get("id") == self.i:
                if "error" in m:
                    raise RuntimeError(f"{method} 失败: {m['error']}")
                return m.get("result", {})

    def ev(self, expr):
        r = self.send(
            "Runtime.evaluate", expression=expr, awaitPromise=True, returnByValue=True
        )
        return r.get("result", {}).get("value")

    def goto(self, url):
        self.send("Page.navigate", url=url)

    def shot(self, path):
        data = self.send(
            "Page.captureScreenshot", format="png", captureBeyondViewport=True
        )["data"]
        with open(path, "wb") as f:
            f.write(base64.b64decode(data))


def main():
    root = sys.argv[1] if len(sys.argv) > 1 else "docs/06-ui-prototype"
    out = sys.argv[2] if len(sys.argv) > 2 else os.path.join(root, "shots")
    os.makedirs(out, exist_ok=True)

    p = Page()
    p.send("Page.enable")
    p.send("Runtime.enable")

    for fname, tag in PAGES:
        url = f"http://127.0.0.1:{PORT}/{fname}"
        p.send(
            "Emulation.setDeviceMetricsOverride",
            width=1440,
            height=1000,
            deviceScaleFactor=1,
            mobile=False,
        )
        p.goto(url)
        time.sleep(1.2)
        size = p.ev(
            "(function(){var d=document.documentElement;"
            "return {w:d.scrollWidth,h:d.scrollHeight};})()"
        )
        if not size:
            raise SystemExit(f"{fname} 页面没加载出来，检查静态服务是否在 {PORT}")
        w = min(int(size["w"]) + 10, 3000)
        h = min(int(size["h"]) + 10, 20000)
        p.send(
            "Emulation.setDeviceMetricsOverride",
            width=w,
            height=h,
            deviceScaleFactor=1,
            mobile=False,
        )
        time.sleep(0.6)
        p.shot(os.path.join(out, f"{tag}.png"))
        head = (p.ev("document.body.innerText") or "")[:60].replace("\n", " / ")
        print(f"SHOT {tag}.png  {w}x{h}  {head}")

    p.ws.close()
    print("PROTO_SHOTS_OK")


if __name__ == "__main__":
    main()
