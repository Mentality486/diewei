#!/usr/bin/env python3
"""用 CDP 驱动无头 Edge：在真实 App 里打开一个有内容的会话，断言回复正文上了屏。

## 为什么不在这里「打字发送」

最初这一版是模拟输入 + 点发送的，做到最后判定**做不到**：
`Input.insertText` / `dispatchKeyEvent` / 直接改 `textarea.value` 三种方式都能
把字写进 Flutter 的语义镜像 DOM（截图看着完全正常），但 Dart 侧的
`TextEditingController` 不更新，`_composer.text` 仍是空的，点发送被
`if (text.trim().isEmpty) return;` 直接吃掉——**一个网络请求都不会发出**。
会误导人的地方正是这里：界面看起来一切正常。

真实编辑元素在 `flt-text-editing-host` 里的 `<input class="transparentTextEditing">`，
但它 `rect=[0,0,0,0]`，focus 与 insertText 都无效。这条路走不通。

所以「发消息能收到流式回复」改用 `diewei-app/test/live_chat_test.dart` 证明
（跑的是 App 自己的 `ConversationRepository` + `SseClient` + `ChatController`，
只是不经过浏览器），本脚本只负责证明**另一半**：

  「后端落库的正文，能原样渲染到用户眼前」

做法不是「截图看着像」而是**先取期望值再断言**：
1. 用 API 拿到该会话最后一条助手消息的正文与 id；
2. 在浏览器里打开这个会话；
3. 断言这段正文出现在 `flt-semantics-host` 的文本里；
4. 截图留证。

期望值来自后端、断言在浏览器里做，两边串起来才叫端到端。
"""
import base64
import json
import sys
import time
import urllib.request

import websocket

CDP = "http://127.0.0.1:9222"


def http_json(path):
    with urllib.request.urlopen(CDP + path, timeout=10) as r:
        return json.load(r)


def api(path, token, body=None, method=None):
    """直接打后端。用来取「屏幕上应该出现什么」这份期望值。"""
    req = urllib.request.Request(
        "http://127.0.0.1:8080/api/v1" + path,
        method=method or ("POST" if body else "GET"),
        data=json.dumps(body).encode() if body else None,
        headers={
            "Authorization": "Bearer " + token,
            "Content-Type": "application/json",
            "Accept": "application/json",
        },
    )
    with urllib.request.urlopen(req, timeout=30) as r:
        return json.loads(r.read().decode())


class Page:
    def __init__(self):
        targets = [t for t in http_json("/json/list") if t["type"] == "page"]
        if not targets:
            raise SystemExit("没有可用的 page target")
        self.ws = websocket.create_connection(
            targets[0]["webSocketDebuggerUrl"], timeout=90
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
            time.sleep(0.5)
        print(f"WARN 等待超时: {label or expr}", file=sys.stderr)
        return False

    def poll(self, expr, timeout=40, label=""):
        """轮询直到表达式返回**真值**，并把这个值原样返回（不压成布尔）。

        `wait_for` 只回 True/False，够用于「有没有出现」；但断言会话卡片时
        还需要拿到卡片的位置与文本才能点进去，所以单独留一个带返回值的版本。
        """
        end = time.time() + timeout
        while time.time() < end:
            try:
                v = self.ev(expr)
                if v:
                    return v
            except Exception:
                pass
            time.sleep(0.5)
        print(f"WARN 轮询超时: {label or expr}", file=sys.stderr)
        return None

    def text(self, n=900):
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

# 登录页的两个输入框例外地可用镜像路径：普通 TextField 的语义节点会把
# insertText 转给真正的 EditableText（对话页的 composer 不会，原因未查明）。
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


def pick_conversation(token):
    """挑一个「有助手回复」的会话，返回 (会话, 助手正文)。"""
    agents = api("/agents?status=ACTIVE", token)["data"]["items"]
    if not agents:
        raise SystemExit("没有 ACTIVE Agent，先跑 start_demo.sh")
    agent = agents[0]
    convs = api(f"/conversations?agentId={agent['id']}&limit=20", token)["data"]["items"]
    for conv in convs:
        if conv.get("messageCount", 0) < 2:
            continue
        msgs = api(
            f"/conversations/{conv['id']}/messages?order=asc&limit=50", token
        )["data"]["items"]
        replies = [m for m in msgs if m.get("role") == "ASSISTANT" and m.get("content")]
        if replies:
            return conv, replies[-1]
    raise SystemExit("没有找到带助手回复的会话：先跑 diewei-app/test/live_chat_test.dart")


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
    p.ev("(()=>{localStorage.clear();sessionStorage.clear();return 1})()")
    p.goto(url)
    time.sleep(7)
    p.ev(SEM_ON)
    time.sleep(2)

    # ① 登录（顺便从登录响应里取令牌，用来取期望值）
    for label, value in (("邮箱", email), ("密码", pwd)):
        box = p.ev(f"({FIND_INPUT})({json.dumps(label)})")
        if box:
            p.click(box["x"], box["y"])
            time.sleep(0.4)
            p.ev(f"({FILL})([{json.dumps(label)}, {json.dumps(value)}])")
    time.sleep(0.6)
    btn = p.ev(f"({CLICK_TEXT})(['登录', false])")
    if btn:
        p.click(btn["x"], btn["y"])
    ok = p.wait_for(
        "(()=>{const h=document.querySelector('flt-semantics-host');"
        "return !!(h && /对话|记忆|成长/.test(h.innerText))})()",
        timeout=60, label="主框架",
    )
    print("LOGIN_OK" if ok else "LOGIN_FAIL")
    if not ok:
        p.shot(f"{out}/07-chat-history-fail.png")
        p.ws.close()
        sys.exit(2)
    time.sleep(3)

    # ② 取期望值：令牌另用一次登录接口拿（浏览器里的令牌在 secure storage，
    #    读不到也不该去读），再按它挑一个有助手回复的会话。
    token = api(
        "/auth/login",
        "",
        {
            "email": email,
            "password": pwd,
            "deviceId": "cdp-app-history",
            "platform": "ANDROID",
            "deviceName": "CDP 截图",
        },
    )["data"]["accessToken"]
    conv, reply = pick_conversation(token)
    expected = reply["content"].strip()
    print(f"  expect conversation={conv['id']} message={reply['id']} "
          f"chars={len(expected)}")
    print("  expect text |", expected.replace("\n", " / ")[:120])

    # ③ 断言在**会话列表**这一层做，而不是进去之后。
    #
    #    实测：进到会话页后，气泡正文不在语义树里——`document.body.innerText`
    #    只剩 34 字（返回、Agent 名、会话标题、新建对话），`flt-semantics` 节点
    #    数掉到 0。截图能看到正文，但**像素正确不等于可断言**：CanvasKit 把
    #    文本画进画布，只有带交互语义的节点才会被提升到 DOM。气泡是纯展示，
    #    所以测不到。这不是 App 的缺陷，是我选错了断言层。
    #
    #    列表层的卡片带最后一条消息的预览，而且那个预览是从库里取来的真内容，
    #    于是把断言挪到这里：**库里那条回复的前 20 字，必须出现在卡片文本里**。
    title = (conv.get("title") or "").strip()
    probe = expected[:20]
    card = p.poll(
        "(()=>{const h=document.querySelector('flt-semantics-host');"
        "if(!h) return null;"
        f"const t={json.dumps(title)}, p={json.dumps(probe)};"
        "const els=Array.from(h.querySelectorAll('flt-semantics'))"
        "  .filter(e=>(e.textContent||'').includes(t)"
        "          && (e.textContent||'').includes(p));"
        "if(!els.length) return null;"
        # 同标题的会话可能不止一条，取面积最小的那张卡片，别点到包住整列的大容器
        "els.sort((a,b)=>{const ra=a.getBoundingClientRect(),"
        "rb=b.getBoundingClientRect();"
        "return ra.width*ra.height-rb.width*rb.height;});"
        "const r=els[0].getBoundingClientRect();"
        "return {x:r.x+r.width/2,y:r.y+r.height/2,"
        "  text:(els[0].textContent||'').trim().slice(0,60)};})()",
        timeout=40, label="卡片预览上屏",
    )
    on_list = bool(card)
    print("LIST_OK" if on_list else "LIST_TEXT_NOT_FOUND")
    if on_list:
        print("  card text |", card["text"].replace("\n", " / "))
    p.shot(f"{out}/07-chat-list.png")

    # ④ 再点进去截正文。这一步只取证不给结论：气泡不在语义树里，
    #    所以「正文上屏」这件事由截图 + 上面那条卡片断言共同承担。
    if on_list:
        p.click(card["x"], card["y"])
        time.sleep(5)
        p.shot(f"{out}/08-chat-history.png")
        head = (p.text(200) or "").replace("\n", " / ")
        print("  conversation head |", head[:120])

    print("HISTORY_OK" if on_list else "HISTORY_FAIL")
    p.ws.close()
    sys.exit(0 if on_list else 3)


if __name__ == "__main__":
    main()
