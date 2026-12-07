#!/usr/bin/env python3
"""用 CDP 驱动无头 Edge 走完「登录 → 五个页签」，逐屏截图。

与 `cdp_login_shot.py` 的差别：
- 那个脚本止步于首页（阶段 5 只有一个空态页）；本脚本要遍历**主框架的五个页签**，
  因此需要按语义树里的文本点底部导航。
- 截图视口设为 430x932（接近真机竖屏），原型是按 375x812 画的，
  真机普遍更宽，用 430 能看到「宽一点会不会撑破」。

关键实测事实（沿用 cdp_login_shot.py 的注释）：
- Flutter Web 的输入框画在 canvas 上，DOM 里没有 input，必须先点
  `flt-semantics-placeholder` 开启语义树，才会暴露带 aria-label 的真 `<input>`。
- 受控组件要用原型上的 value setter 赋值再派发 input 事件，直接 `inp.value = v`
  可能被判成「没变化」而不触发 onChanged。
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
        data = self.send("Page.captureScreenshot", format="png")["data"]
        with open(path, "wb") as f:
            f.write(base64.b64decode(data))

    def click(self, x, y):
        for t in ("mousePressed", "mouseReleased"):
            self.send(
                "Input.dispatchMouseEvent", type=t, x=x, y=y, button="left",
                clickCount=1,
            )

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

    def text(self, n=400):
        return (
            self.ev(
                "(()=>{const h=document.querySelector('flt-semantics-host');"
                f"return h?h.innerText.slice(0,{n}):''}})()"
            )
            or ""
        )


SEM_ON = (
    "(()=>{const p=document.querySelector('flt-semantics-placeholder');"
    "if(p){p.click();return 'clicked'}return 'already'})()"
)

FIND_INPUT = """(label)=>{
  const h=document.querySelector('flt-semantics-host');
  if(!h) return null;
  const inp=Array.from(h.querySelectorAll('input,textarea'))
      .find(e=>(e.getAttribute('aria-label')||'').includes(label));
  if(!inp) return null;
  const r=inp.getBoundingClientRect();
  return {x:r.x+r.width/2, y:r.y+r.height/2, w:r.width, h:r.height};
}"""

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

# 按可见文本找可点节点。Flutter 把按钮暴露成 [role=button]，
# 底部导航的每一项也是 role=tab 或带 aria-label 的节点，两种都试。
#
# **`contains` 必须能关掉**：点「对话」页签时，AppBar 上的「新建对话」按钮
# 也含「对话」二字且排在前面，于是子串匹配点到了它、凭空建出一个空会话
# （打开 02-chat.png 发现标题是「新对话」才注意到）。页签一律走 exact。
CLICK_TEXT = """([txt, exact])=>{
  const h=document.querySelector('flt-semantics-host');
  if(!h) return null;
  const all=Array.from(h.querySelectorAll(
    'flt-semantics[role=button],flt-semantics[role=tab],button,[aria-label]'));
  const label=e=>((e.getAttribute('aria-label')||'')+' '+(e.textContent||'')).trim();
  const hit=exact
    ? all.find(e=>{const s=label(e);return s===txt||s.split('\\n').map(x=>x.trim()).includes(txt);})
    : all.find(e=>label(e).includes(txt));
  if(!hit) return null;
  const r=hit.getBoundingClientRect();
  if(r.width===0||r.height===0) return null;
  return {x:r.x+r.width/2, y:r.y+r.height/2};
}"""


def main():
    url = sys.argv[1] if len(sys.argv) > 1 else "http://127.0.0.1:8081/"
    out = sys.argv[2] if len(sys.argv) > 2 else "/tmp"
    email = sys.argv[3] if len(sys.argv) > 3 else "demo@diewei.local"
    pwd = sys.argv[4] if len(sys.argv) > 4 else "demo12345678"

    p = Page()
    p.send("Page.enable")
    p.send("Runtime.enable")
    p.send(
        "Emulation.setDeviceMetricsOverride",
        width=430, height=932, deviceScaleFactor=2, mobile=True,
    )

    p.goto(url)
    time.sleep(4)
    # 从「未登录」开始：上一次跑留下的令牌会让首屏直接进首页。
    p.ev("(()=>{localStorage.clear();sessionStorage.clear();return 1})()")
    p.goto(url)
    time.sleep(7)
    p.ev(SEM_ON)
    time.sleep(2)

    p.shot(f"{out}/01-login.png")
    print("SHOT 01-login.png |", p.text(160).replace("\n", " / "))

    e_box = p.ev(f"({FIND_INPUT})('邮箱')")
    w_box = p.ev(f"({FIND_INPUT})('密码')")
    print("  email box:", e_box, "pwd box:", w_box)

    if e_box:
        p.click(e_box["x"], e_box["y"])
        time.sleep(0.5)
        print("  fill email:", p.ev(f"({FILL})(['邮箱', {json.dumps(email)}])"))
    if w_box:
        p.click(w_box["x"], w_box["y"])
        time.sleep(0.5)
        print("  fill pwd:", p.ev(f"({FILL})(['密码', {json.dumps(pwd)}])"))
    time.sleep(0.8)

    btn = p.ev(f"({CLICK_TEXT})(['登录', false])")
    print("  login button:", btn)
    if btn:
        p.click(btn["x"], btn["y"])
    else:
        p.click(215, 560)

    ok = p.wait_for(
        "(()=>{const h=document.querySelector('flt-semantics-host');"
        "return !!(h && /对话|记忆|成长/.test(h.innerText))})()",
        timeout=60, label="主框架",
    )
    print("LOGIN_OK" if ok else "LOGIN_FAIL")
    time.sleep(3)
    p.ev(SEM_ON)
    time.sleep(1)

    tabs = [
        ("02-chat", "对话"),
        ("03-memory", "记忆"),
        ("04-growth", "成长"),
        ("05-knowledge", "知识"),
        ("06-account", "我的"),
    ]
    for name, label in tabs:
        box = p.ev(f"({CLICK_TEXT})([{json.dumps(label)}, true])")
        if box:
            p.click(box["x"], box["y"])
            time.sleep(2.5)
        else:
            print(f"  WARN 找不到页签 {label}")
        p.shot(f"{out}/{name}.png")
        print(f"SHOT {name}.png |", p.text(200).replace("\n", " / "))

    p.ws.close()


if __name__ == "__main__":
    main()
