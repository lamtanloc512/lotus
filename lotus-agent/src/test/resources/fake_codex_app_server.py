"""A stand-in for `codex app-server`: just enough of its JSON-RPC protocol for CodexServerTest.

A turn whose text has "run" runs `touch made.txt` after asking; "edit" asks before it writes a.txt; "spawn" starts a
sub-agent on thread th2 that speaks before its spawn ends, runs `mvn test` (with "ask", first asks to run
`make clean`), and finishes after the turn's own thread did (with "silent", never says it finished); anything else answers "hello". The approvals it asks
for are answered by the client on the same input.
"""
import json
import os
import sys

THREAD = "th1"


def send(msg):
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


def finish(turn, status="completed"):
    note("thread/tokenUsage/updated", turnId=turn, tokenUsage={
        "last": {"inputTokens": 8, "cachedInputTokens": 2, "outputTokens": 3, "reasoningOutputTokens": 0, "totalTokens": 13},
        "total": {"inputTokens": 8, "cachedInputTokens": 2, "outputTokens": 3, "reasoningOutputTokens": 0, "totalTokens": 13},
        "modelContextWindow": 1000})
    note("turn/completed", turn={"id": turn, "status": status, "items": []})


while True:
    msg = read()
    method = msg.get("method")
    if "id" not in msg:
        continue  # a notification, such as initialized
    if method == "initialize":
        send({"jsonrpc": "2.0", "id": msg["id"], "result": {"userAgent": "fake"}})
    elif method == "thread/start":
        send({"jsonrpc": "2.0", "id": msg["id"], "result": {"thread": {"id": THREAD}}})
    elif method == "turn/interrupt":
        send({"jsonrpc": "2.0", "id": msg["id"], "result": {}})
    elif method == "thread/read":
        described(msg)
    elif method == "turn/start":
        turns += 1
        turn = "t%d" % turns
        params = msg["params"]
        cwd = params.get("cwd", ".")
        text = params["input"][0]["text"]
        send({"jsonrpc": "2.0", "id": msg["id"], "result": {"turn": {"id": turn, "status": "inProgress", "items": []}}})
        note("turn/started", turn={"id": turn})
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
                    "changes": [{"path": path, "kind": {"type": "update"}, "diff": "-before\n+after\n"}]}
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
    else:
        send({"jsonrpc": "2.0", "id": msg["id"], "error": {"code": -32601, "message": "unknown " + str(method)}})
