#!/usr/bin/env python3
"""用 CDP 驱动无头 Edge 走完「登录 → 首页」，逐步截图。

为什么必须让页面自己登录：Flutter Web 把令牌存在 flutter_secure_storage 里，
它的 web 实现是 localStorage + AES-GCM（密钥也在 localStorage，IV 随机），
密文格式属内部约定，没法「预先塞一个 token 再刷新」。

输入方式的关键点：Flutter Web 的输入框是画在 canvas 上的，DOM 里没有 input；
但开启语义树（点 flt-semantics-placeholder）后会生成 flt-semantics 节点，
点一下就能让 Flutter 在 flt-text-editing-host 里创建真正的 <input>，
再往那个 input 里灌值并派发 input 事件，Flutter 才会收到。
"""
import base64
import json
import sys
import time

import websocket


def http_json(path):
    import urllib.request

    with urllib.request.urlopen("http://127.0.0.1:9222" + path, timeout=10) as r:
        return json.load(r)


class Page:
    def __init__(self):
        targets = [t for t in http_json("/json/list") if t["type"] == "page"]
        if not targets:
            raise SystemExit("没有可用的 page target")
        self.ws = websocket.create_connection(
            targets[0]["webSocketDebuggerUrl"], timeout=30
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
        data = self.send("Page.captureScreenshot", format="png")["data"]
        with open(path, "wb") as f:
            f.write(base64.b64decode(data))

    def click(self, x, y):
        self.send("Input.dispatchMouseEvent", type="mousePressed", x=x, y=y,
                  button="left", clickCount=1)
        self.send("Input.dispatchMouseEvent", type="mouseReleased", x=x, y=y,
                  button="left", clickCount=1)

    def wait_for(self, expr, timeout=40, label=""):
        end = time.time() + timeout
        while time.time() < end:
            try:
                if self.ev(expr):
                    return True
            except Exception:
                pass
            time.sleep(0.4)
        print(f"WARN 等待超时: {label or expr}", file=sys.stderr)
        return False


SEM_ON = "(()=>{const p=document.querySelector('flt-semantics-placeholder');if(p){p.click();return 'clicked'}return 'already'})()"

# 按 aria-label 找输入框。
# 关键事实（实测）：开启语义树后，Flutter Web 会把 TextField 暴露成**真正的 <input>**，
# 并且带 aria-label。之前按 role=textbox 匹配不到——它的 role 属性是空的。
FIND_INPUT = """(label)=>{
  const h=document.querySelector('flt-semantics-host');
  if(!h) return null;
  const inp=Array.from(h.querySelectorAll('input,textarea'))
      .find(e=>(e.getAttribute('aria-label')||'').includes(label));
  if(!inp) return null;
  const r=inp.getBoundingClientRect();
  return {x:r.x+r.width/2, y:r.y+r.height/2, w:r.width, h:r.height};
}"""

# 直接给那个 <input> 赋值并派发事件。
# 用原型上的 value setter 而非 inp.value = v：React/Flutter 这类受控组件会记录
# 上一次的 value，直接赋值可能被判为「没变化」而不触发 onChanged。
FILL = """([label, v])=>{
  const h=document.querySelector('flt-semantics-host');
  const inp=Array.from(h.querySelectorAll('input,textarea'))
      .find(e=>(e.getAttribute('aria-label')||'').includes(label));
  if(!inp) return 'no-input';
  inp.focus();
  const proto=inp.tagName==='INPUT'?HTMLInputElement.prototype:HTMLTextAreaElement.prototype;
  Object.getOwnPropertyDescriptor(proto,'value').set.call(inp, v);
  inp.dispatchEvent(new Event('input',{bubbles:true}));
  inp.dispatchEvent(new Event('change',{bubbles:true}));
  return 'ok:'+inp.value;
}"""


def main():
    url = sys.argv[1] if len(sys.argv) > 1 else "http://127.0.0.1:8081/"
    out = sys.argv[2] if len(sys.argv) > 2 else "docs/05-engineering/assets"
    email = sys.argv[3] if len(sys.argv) > 3 else "demo@diewei.local"
    pwd = sys.argv[4] if len(sys.argv) > 4 else "demo12345678"

    p = Page()
    p.send("Page.enable")
    p.send("Runtime.enable")
    p.send("Emulation.setDeviceMetricsOverride", width=1200, height=900,
           deviceScaleFactor=1, mobile=False)

    p.goto(url)
    time.sleep(4)

    # 每次都从「未登录」开始：清掉 local/deployed 存储后重载，
    # 否则上一次跑留下的令牌会让首屏直接进首页，截不到登录页。
    p.ev("(()=>{localStorage.clear();sessionStorage.clear();return 1})()")
    p.goto(url)
    time.sleep(6)
    p.ev(SEM_ON)
    time.sleep(2)

    p.shot(f"{out}/01-login.png")
    print("SHOT 01-login.png")
    print("  page text:", json.dumps((p.ev(
        "(()=>{const h=document.querySelector('flt-semantics-host');return h?h.innerText.slice(0,200):''})()") or "")[:200]))

    # 邮箱
    e_box = p.ev(f"({FIND_INPUT})('邮箱')")
    w_box = p.ev(f"({FIND_INPUT})('密码')")
    print("  email box:", e_box, " pwd box:", w_box)

    if e_box:
        p.click(e_box["x"], e_box["y"]); time.sleep(0.6)
        print("  fill email:", p.ev(f"({FILL})(['邮箱', {json.dumps(email)}])"))
    if w_box:
        p.click(w_box["x"], w_box["y"]); time.sleep(0.6)
        print("  fill pwd:", p.ev(f"({FILL})(['密码', {json.dumps(pwd)}])"))
    time.sleep(1)
    p.shot(f"{out}/02-filled.png")
    print("SHOT 02-filled.png")

    # 登录按钮：语义树里 role=button 且文本为「登录」
    btn = p.ev("""(()=>{
      const h=document.querySelector('flt-semantics-host');
      const bs=Array.from(h.querySelectorAll('flt-semantics[role=button],button'));
      const b=bs.find(e=>/登录/.test(e.textContent||e.getAttribute('aria-label')||''));
      if(!b) return null;
      const r=b.getBoundingClientRect();
      return {x:r.x+r.width/2,y:r.y+r.height/2,txt:(b.textContent||'').slice(0,10)};
    })()""")
    print("  login button:", btn)
    if btn:
        p.click(btn["x"], btn["y"])
    else:
        p.click(600, 540)

    ok = p.wait_for(
        "(()=>{const h=document.querySelector('flt-semantics-host');"
        "return !!(h && /演示账号|还没有对话/.test(h.innerText))})()",
        timeout=40, label="首页",
    )
    time.sleep(2)
    p.ev(SEM_ON)
    time.sleep(1)
    p.shot(f"{out}/03-home.png")
    print("SHOT 03-home.png")
    print("LOGIN_OK" if ok else "LOGIN_FAIL")
    p.ws.close()


if __name__ == "__main__":
    main()
