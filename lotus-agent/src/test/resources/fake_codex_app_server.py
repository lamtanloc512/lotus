"""A stand-in for `codex app-server`: just enough of its JSON-RPC protocol for CodexServerTest.

A turn whose text has "run" runs `touch made.txt` after asking; "edit" asks before it writes a.txt; "spawn" starts a
sub-agent on thread th2 that speaks before its spawn ends, runs `mvn test` (with "ask", first asks to run
`make clean`), and finishes after the turn's own thread did (with "silent", never says it finished); "die" ends the whole process
abruptly with a line on stderr; "stall" says one thing and then nothing, and ignores an interrupt; "hang" never answers
`turn/start`; "steer" runs `sleep 1` and waits for a `turn/steer` (with "compact", refusing it as a compact turn), then
answers what it heard; "script [..]" runs the JSON list's steps in order ({"text": t}, {"think": t}, a command
{"tool": id, "ok": b, "ask": b} asked of the client when "ask" and failing when not "ok", {"hang": true} waiting for an
interrupt); "quick" answers "hello" in one write, the whole turn before `turn/start`'s answer (as a
client whose reader runs ahead of the caller sees it); anything else answers
"hello". A `turn/steer` naming another turn, or none running, is refused. With FAKE_CODEX_STATE set to a folder, every method it gets is appended
to `fake.log` there and threads are kept in `threads` there, so a process started again can resume them. The approvals it asks
for are answered by the client on the same input.
"""
import json
import os
import sys

THREAD = "th1"


HELD = None  # a "quick" turn's lines, written at once when it ends


def send(msg):
    if HELD is not None:
        HELD.append(json.dumps(msg) + "\n")
        return
    sys.stdout.write(json.dumps(msg) + "\n")
    sys.stdout.flush()


def note(method, **params):
    params.setdefault("threadId", THREAD)
    send({"jsonrpc": "2.0", "method": method, "params": params})


def read():
    line = sys.stdin.readline()
    if not line:
        sys.exit(0)
    return json.loads(line)


turns = 0
asks = 100
STATE = os.environ.get("FAKE_CODEX_STATE")  # a folder to log to and keep threads in; none: neither


def log(line):
    if STATE:
        with open(os.path.join(STATE, "fake.log"), "a") as f:
            f.write(line + "\n")


def trusted(method, params):
    """Logs the trust level the thread's settings give its folder, to the file `trust` in the state folder."""
    if STATE:
        projects = params.get("config", {}).get("projects", {})
        level = projects.get(params.get("cwd", ""), {}).get("trust_level", "none")
        with open(os.path.join(STATE, "trust"), "a") as f:
            f.write("%s %s\n" % (method, level))


def known(thread):
    path = os.path.join(STATE or "", "threads")
    return bool(STATE) and os.path.exists(path) and thread in open(path).read().split()


def described(msg):
    tid = msg["params"]["threadId"]
    send({"jsonrpc": "2.0", "id": msg["id"], "result": {"thread": {
        "id": tid, "agentNickname": "Ada", "agentRole": "worker", "model": "gpt-x", "parentThreadId": THREAD,
        "preview": "Write the test"}}})


def ask(method, turn, thread=THREAD, **params):
    """Sends a request for approval and waits for its answer: the decision, or 'interrupted'."""
    global asks
    asks += 1
    send({"jsonrpc": "2.0", "id": asks, "method": method,
          "params": dict(threadId=thread, turnId=turn, **params)})
    while True:
        msg = read()
        if msg.get("method") == "thread/read":
            described(msg)
            continue
        if msg.get("id") == asks and "method" not in msg:
            return msg["result"]["decision"]
        if msg.get("method") == "turn/interrupt":
            send({"jsonrpc": "2.0", "id": msg["id"], "result": {}})
            return "interrupted"


def steered(msg, turn, compact=False):
    """Answers a turn/steer for `turn`: taken (the input goes into the thread as a userMessage item), or refused."""
    params = msg["params"]
    if compact:
        send({"jsonrpc": "2.0", "id": msg["id"], "error": {"code": -32600, "message": "turn cannot be steered",
              "data": {"codexErrorInfo": {"activeTurnNotSteerable": {"turnKind": "compact"}}}}})
        return None
    if params.get("expectedTurnId") != turn:
        send({"jsonrpc": "2.0", "id": msg["id"], "error": {"code": -32600, "message":
              "expected active turn id `%s` but found `%s`" % (params.get("expectedTurnId"), turn)}})
        return None
    send({"jsonrpc": "2.0", "id": msg["id"], "result": {"turnId": turn}})
    note("item/started", turnId=turn, item={"id": "u-" + params.get("clientUserMessageId", ""), "type": "userMessage",
                                            "clientId": params.get("clientUserMessageId"), "content": params["input"]})
    return params["input"][0]["text"]


def finish(turn, status="completed"):
    note("thread/tokenUsage/updated", turnId=turn, tokenUsage={
        "last": {"inputTokens": 8, "cachedInputTokens": 2, "outputTokens": 3, "reasoningOutputTokens": 0, "totalTokens": 13},
        "total": {"inputTokens": 8, "cachedInputTokens": 2, "outputTokens": 3, "reasoningOutputTokens": 0, "totalTokens": 13},
        "modelContextWindow": 1000})
    note("turn/completed", turn={"id": turn, "status": status, "items": []})


def scripted(turn, cwd, steps):
    for n, step in enumerate(steps):
        if "text" in step:
            note("item/agentMessage/delta", turnId=turn, itemId="m%d" % n, delta=step["text"])
        elif "think" in step:
            note("item/reasoning/textDelta", turnId=turn, itemId="r%d" % n, delta=step["think"])
        elif "tool" in step:
            item = {"id": step["tool"], "type": "commandExecution", "command": "echo " + step["tool"], "cwd": cwd,
                    "status": "inProgress", "commandActions": []}
            note("item/started", turnId=turn, item=item)
            decision = "accept"
            if step.get("ask"):
                decision = ask("item/commandExecution/requestApproval", turn, itemId=step["tool"],
                               command=item["command"], cwd=cwd)
            if decision == "interrupted":
                finish(turn, "interrupted")
                return
            if decision == "accept":
                item.update(status="completed" if step.get("ok") else "failed", exitCode=0 if step.get("ok") else 1,
                            aggregatedOutput="ran")
            else:
                item.update(status="declined")
            note("item/completed", turnId=turn, item=item)
        elif "hang" in step:
            while True:
                other = read()
                if other.get("method") == "turn/interrupt":
                    send({"jsonrpc": "2.0", "id": other["id"], "result": {}})
                    finish(turn, "interrupted")
                    return
                if other.get("method") == "thread/read":
                    described(other)
    finish(turn)


while True:
    msg = read()
    method = msg.get("method")
    if "id" not in msg:
        continue  # a notification, such as initialized
    log(str(method))
    if method == "initialize":
        send({"jsonrpc": "2.0", "id": msg["id"], "result": {"userAgent": "fake"}})
    elif method == "thread/start" or method == "thread/resume":
        trusted(method, msg["params"])
        if method == "thread/resume":
            if known(msg["params"]["threadId"]):
                send({"jsonrpc": "2.0", "id": msg["id"], "result": {"thread": {"id": msg["params"]["threadId"]}}})
            else:
                send({"jsonrpc": "2.0", "id": msg["id"], "error": {"code": -32600, "message": "no rollout found"}})
            continue
        if STATE:
            with open(os.path.join(STATE, "threads"), "a") as f:
                f.write(THREAD + "\n")
        send({"jsonrpc": "2.0", "id": msg["id"], "result": {"thread": {"id": THREAD}}})
    elif method == "thread/unsubscribe":
        send({"jsonrpc": "2.0", "id": msg["id"], "result": {"status": "unsubscribed"}})
    elif method == "turn/interrupt":
        send({"jsonrpc": "2.0", "id": msg["id"], "result": {}})
    elif method == "turn/steer":
        send({"jsonrpc": "2.0", "id": msg["id"], "error": {"code": -32600, "message": "no active turn to steer"}})
    elif method == "thread/read":
        described(msg)
    elif method == "turn/start":
        turns += 1
        turn = "t%d" % turns
        params = msg["params"]
        cwd = params.get("cwd", ".")
        text = params["input"][0]["text"]
        if STATE:
            with open(os.path.join(STATE, "inputs"), "a") as f:
                f.write(text.replace("\n", " ") + "\n")
        if "hang" in text and not text.startswith("script "):
            while True:
                read()  # never answers turn/start
        if "quick" in text:
            HELD = []
        send({"jsonrpc": "2.0", "id": msg["id"], "result": {"turn": {"id": turn, "status": "inProgress", "items": []}}})
        note("turn/started", turn={"id": turn})
        if text.startswith("script "):
            scripted(turn, cwd, json.loads(text[len("script "):]))
            continue
        if "noise" in text:
            sys.stdout.write("this is not json\n")
            sys.stdout.write("{\"method\": 5, \"params\": [1, 2]}\n")
            sys.stdout.flush()
        if "die" in text:
            sys.stderr.write("fatal: boom\n")
            sys.stderr.flush()
            os._exit(3)
        if "stall" in text:
            note("item/agentMessage/delta", turnId=turn, itemId="m%d" % turns, delta="thinking")
            while True:  # says nothing more and ignores an interrupt
                other = read()
                if other.get("method") == "turn/interrupt":
                    send({"jsonrpc": "2.0", "id": other["id"], "result": {}})
                elif other.get("method") == "thread/read":
                    described(other)
        if "spawn" in text:
            child = "th2"
            spawn = {"id": "sp1", "type": "collabAgentToolCall", "tool": "spawnAgent", "status": "inProgress",
                     "senderThreadId": THREAD, "receiverThreadIds": [], "prompt": "Write the test", "model": "gpt-x",
                     "agentsStates": {}}
            note("item/started", turnId=turn, item=spawn)
            note("thread/status/changed", threadId=child, status={"type": "active", "activeFlags": []})
            note("turn/started", threadId=child, turn={"id": "t9"})
            test = {"id": "c2", "type": "commandExecution", "command": "mvn test", "cwd": cwd, "status": "inProgress",
                    "commandActions": []}
            note("item/started", threadId=child, turnId="t9", item=test)
            if "root" in text:  # the child speaks of the thread that started it
                note("item/completed", threadId=child, turnId="t9", item={
                    "id": "up", "type": "subAgentActivity", "kind": "started", "agentThreadId": THREAD,
                    "agentPath": "/root", "model": "gpt-x"})
                note("item/completed", threadId=child, turnId="t9", item={
                    "id": "msg", "type": "collabAgentToolCall", "tool": "sendMessage", "status": "completed",
                    "senderThreadId": child, "receiverThreadIds": [THREAD],
                    "agentsStates": {THREAD: {"status": "running"}}})
            spawn.update(status="completed", receiverThreadIds=[child], agentsStates={child: {"status": "running"}})
            note("item/completed", turnId=turn, item=spawn)
            if "ask" in text:
                clean = {"id": "c3", "type": "commandExecution", "command": "make clean", "cwd": cwd,
                         "status": "inProgress", "commandActions": []}
                note("item/started", threadId=child, turnId="t9", item=clean)
                decision = ask("item/commandExecution/requestApproval", "t9", thread=child, itemId="c3",
                               command="make clean", cwd=cwd)
                clean.update(status="completed" if decision == "accept" else "declined", exitCode=0,
                             aggregatedOutput="cleaned")
                note("item/completed", threadId=child, turnId="t9", item=clean)
            test.update(status="completed", exitCode=0, aggregatedOutput="BUILD SUCCESS")
            note("item/completed", threadId=child, turnId="t9", item=test)
            note("item/agentMessage/delta", threadId=child, turnId="t9", itemId="cm1", delta="Tests pass.")
            note("item/agentMessage/delta", turnId=turn, itemId="m%d" % turns, delta="I spawned 1 agent.")
            finish(turn)
            if "silent" in text:
                continue  # the child's end never comes
            note("thread/tokenUsage/updated", threadId=child, turnId="t9", tokenUsage={
                "last": {"inputTokens": 50, "cachedInputTokens": 0, "outputTokens": 5, "reasoningOutputTokens": 0,
                         "totalTokens": 55}, "total": {}, "modelContextWindow": 1000})
            note("turn/completed", threadId=child, turn={"id": "t9", "status": "completed", "items": []})
            continue
        if "steer" in text:
            item = {"id": "c1", "type": "commandExecution", "command": "sleep 1", "cwd": cwd,
                    "status": "inProgress", "commandActions": []}
            note("item/started", turnId=turn, item=item)
            heard = ""
            while True:
                other = read()
                if other.get("method") == "turn/steer":
                    heard = steered(other, turn, compact="compact" in text) or ""
                    if heard or "compact" in text:
                        break
                elif other.get("method") == "turn/interrupt":
                    send({"jsonrpc": "2.0", "id": other["id"], "result": {}})
                    heard = None
                    break
            if heard is None:
                finish(turn, "interrupted")
                continue
            item.update(status="completed", exitCode=0, aggregatedOutput="")
            note("item/completed", turnId=turn, item=item)
            note("item/agentMessage/delta", turnId=turn, itemId="m%d" % turns,
                 delta=("heard: " + heard) if heard else "heard nothing")
            finish(turn)
            continue
        if "run" in text:
            item = {"id": "c1", "type": "commandExecution", "command": "touch made.txt", "cwd": cwd,
                    "status": "inProgress", "commandActions": []}
            note("item/started", turnId=turn, item=item)
            decision = ask("item/commandExecution/requestApproval", turn, itemId="c1", command="touch made.txt", cwd=cwd)
            if decision == "interrupted":
                finish(turn, "interrupted")
                continue
            if decision == "accept":
                with open(os.path.join(cwd, "made.txt"), "w") as f:
                    f.write("made\n")
                item.update(status="completed", exitCode=0, aggregatedOutput="ok")
            else:
                item.update(status="declined")
            note("item/completed", turnId=turn, item=item)
        elif "edit" in text:
            path = os.path.join(cwd, "a.txt")
            item = {"id": "p1", "type": "fileChange", "status": "inProgress",
                    "changes": [{"path": path, "kind": {"type": "update"}, "diff": "@@ -1 +1 @@\n-before\n+after\n"}]}
            note("item/started", turnId=turn, item=item)
            decision = ask("item/fileChange/requestApproval", turn, itemId="p1", reason="change a")
            if decision == "interrupted":
                finish(turn, "interrupted")
                continue
            if decision == "accept":
                with open(path, "w") as f:
                    f.write("after\n")
                item.update(status="completed")
            else:
                item.update(status="declined")
            note("item/completed", turnId=turn, item=item)
        note("item/agentMessage/delta", turnId=turn, itemId="m%d" % turns, delta="hello")
        finish(turn)
        if HELD is not None:
            sys.stdout.write("".join(HELD[1:] + HELD[:1]))
            sys.stdout.flush()
            HELD = None
    else:
        send({"jsonrpc": "2.0", "id": msg["id"], "error": {"code": -32601, "message": "unknown " + str(method)}})
