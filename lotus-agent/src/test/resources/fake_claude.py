"""A stand-in for `claude -p --input-format stream-json --output-format stream-json`: it speaks Claude Code's
stream-json and control protocol from a script chosen by the request's words, in the folder it is started in.

  hello    a reply and a result
  run it   Bash `touch made.txt`, asked of the host; made only when allowed
  edit it  Edit notes.txt (`one` -> `two`), asked; the result carries the file's text before
  todo     a TodoWrite plan
  task it  a Task sub-agent whose Bash `touch sub.txt` is asked of the host, then its answer and the reply
  plan     ExitPlanMode with a plan, asked; the host is expected to refuse it
  question AskUserQuestion with two questions (one multiple), asked; the reply repeats the answers it was given,
           or the message it was denied with
  bad question  AskUserQuestion whose input has no questions, asked; the reply repeats the message it was denied with
  broke    Claude Code's own error message and an error result (a spent credit balance)
  die      ends the process without a result
  stall    says one thing and then nothing, whatever it is sent
  steer    Bash `sleep 1`, then waits for a user line with a uuid (a steer): it is `queued`, `started` after the
           tool's result, and the reply says what it heard
  steer late  a reply, then waits for a steer, ends the turn, and runs the steer as a turn of its own
  script [..]  the JSON list's steps in order: {"text": t}, {"think": t}, a Bash call {"tool": id, "ok": b, "ask": b}
           (asked of the host when "ask"; failed when not "ok"), {"hang": true} (nothing more until an interrupt)
  steer stop  Bash `sleep 1`, a steer, then answers cancel_async_message (`cancelled`) until an interrupt
  background  Bash `sleep 60` (toolu_9) until background_tasks names it: then its result says where it runs, and
           a reply; background_tasks naming another call answers backgrounded false
  report later  a reply and a result; a second later a background command's end and a turn of its own that
           answers it, as Claude Code starts one to take in a sub-agent's report

With `--log FILE`, every line it reads is also appended to FILE.input.

Between turns it answers `set_model` (an error for `no-such`), `apply_flag_settings`, `mcp_status`, `mcp_authenticate`
and `mcp_reconnect`. Its MCP servers are `linear`, which needs a sign-in until FILE.signed exists (the browser's
part, which a test plays), and `local`, connected; `mcp_authenticate` of another server is refused. Once its input
ends it exits, or lingers 30 s while FILE.linger exists.

`auth status [--text]` says Ann is signed in. `--log FILE` (before Claude Code's arguments) appends each command line to FILE; `--resume ID` is the session's id.
"""
import json
import os
import sys
import time

args = sys.argv[1:]
log = None
if args[:1] == ["--log"]:
    log, args = args[1], args[2:]
    with open(log, "a") as f:
        f.write(json.dumps(args) + "\n")
if args[:2] == ["auth", "status"]:
    if "--text" in args:
        print("Profile: credentials-file · user_oauth\nOrganization: Ann's Org · 1234\nEmail: ann@example.com")
    else:
        print(json.dumps({"loggedIn": True, "authMethod": "oauth_token", "apiProvider": "firstParty"}))
    sys.exit(0)
session = args[args.index("--resume") + 1] if "--resume" in args else "sess-1"
model = args[args.index("--model") + 1] if "--model" in args else "claude-opus-5-5"
started = False
asked = 0


def out(o):
    sys.stdout.write(json.dumps(o) + "\n")
    sys.stdout.flush()


if session.startswith("lost-"):  # a conversation Claude Code no longer has, as a stale --resume finds it
    sys.stderr.write("No conversation found with session ID: " + session + "\n")
    sys.stderr.flush()
    if session.startswith("lost-quiet"):  # said only on the error stream, with no result line
        sys.exit(1)
    out({"type": "result", "subtype": "error_during_execution", "is_error": True, "session_id": session,
         "errors": ["No conversation found with session ID: " + session]})
    sys.exit(0)


def read():
    line = sys.stdin.readline()
    if line and log:
        with open(log + ".input", "a") as f:
            f.write(line)
    return json.loads(line) if line else None


pending = []  # (uuid, text) of steers read and not taken in yet


def lifecycle(uuid, state):
    out({"type": "command_lifecycle", "command_uuid": uuid, "state": state, "uuid": "lc-" + state,
         "session_id": session})


def controlled(msg):
    """Answers a control request read during a turn; True for an interrupt."""
    sub = msg["request"].get("subtype")
    body = {}
    if sub == "cancel_async_message":
        uuid = msg["request"].get("message_uuid")
        found = [p for p in pending if p[0] == uuid]
        for p in found:
            pending.remove(p)
            lifecycle(uuid, "cancelled")
        body = {"cancelled": bool(found)}
    elif sub == "interrupt":
        body = {"still_queued": [p[0] for p in pending]}
    out({"type": "control_response", "response": {"subtype": "success", "request_id": msg["request_id"],
                                                  "response": body}})
    if sub == "interrupt":
        out({"type": "result", "subtype": "error_during_execution", "is_error": True, "session_id": session})
        return True
    return False


def steered(until_interrupt=False):
    """Reads during a turn until a steer comes (or, with until_interrupt, an interrupt): the steer's text."""
    text = None
    while True:
        msg = read()
        if msg is None:
            sys.exit(0)
        if msg.get("type") == "user" and msg.get("uuid"):
            lifecycle(msg["uuid"], "queued")
            pending.append((msg["uuid"], msg["message"]["content"]))
            text = msg["message"]["content"]
            if not until_interrupt:
                return text
        elif msg.get("type") == "control_request" and controlled(msg):
            return text


def take():
    """The steers read so far, taken in by the model now."""
    taken = list(pending)
    pending.clear()
    for uuid, _ in taken:
        lifecycle(uuid, "started")
    return taken


def servers():
    signed = log is not None and os.path.exists(log + ".signed")
    return [{"name": "linear", "status": "connected" if signed else "needs-auth"},
            {"name": "local", "status": "connected"}]


def init():
    global started
    out({"type": "system", "subtype": "hook_started", "hook_name": "SessionStart:startup"})
    if not started:
        out({"type": "system", "subtype": "init", "session_id": session, "model": model, "tools": ["Bash", "Edit"],
             "mcp_servers": servers()})
        started = True


def assistant(blocks, n=1, parent=None):
    out({"type": "assistant", "uuid": "u%d" % n, "session_id": session, "parent_tool_use_id": parent,
         "message": {"id": "msg_%d" % n, "model": model, "role": "assistant", "content": blocks,
                     "usage": {"input_tokens": 10, "cache_creation_input_tokens": 5, "cache_read_input_tokens": 100,
                               "output_tokens": 2}}})


def result(output=7):
    out({"type": "result", "subtype": "success", "is_error": False, "result": "ok", "session_id": session,
         "num_turns": 1, "duration_ms": 5, "total_cost_usd": 0.01, "usage": {"input_tokens": 10, "output_tokens": output}})


def ask(tool, tool_use, inp):
    """Asks the host; the answer, skipping its other lines (a mode change)."""
    global asked
    asked += 1
    rid = "req-%d" % asked
    out({"type": "control_request", "request_id": rid,
         "request": {"subtype": "can_use_tool", "tool_name": tool, "input": inp, "tool_use_id": tool_use}})
    while True:
        msg = read()
        if msg is None:
            sys.exit(0)
        if msg.get("type") == "control_response" and msg["response"].get("request_id") == rid:
            return msg["response"]["response"]
        if msg.get("type") == "control_request":
            out({"type": "control_response",
                 "response": {"subtype": "success", "request_id": msg["request_id"], "response": {}}})


def tool_result(tool_use, text, error=False, extra=None, parent=None):
    o = {"type": "user", "session_id": session, "parent_tool_use_id": parent,
         "message": {"role": "user", "content": [{"type": "tool_result", "tool_use_id": tool_use, "content": text,
                                                  "is_error": error}]}}
    if extra:
        o["tool_use_result"] = extra
    out(o)


def scripted(steps):
    for n, step in enumerate(steps, 1):
        if "text" in step:
            assistant([{"type": "text", "text": step["text"]}], n)
        elif "think" in step:
            assistant([{"type": "thinking", "thinking": step["think"]}], n)
        elif "tool" in step:
            inp = {"command": "echo " + step["tool"]}
            assistant([{"type": "tool_use", "id": step["tool"], "name": "Bash", "input": inp}], n)
            if step.get("ask") and ask("Bash", step["tool"], inp).get("behavior") != "allow":
                tool_result(step["tool"], "denied", True)
            else:
                tool_result(step["tool"], "ran" if step.get("ok") else "failed", not step.get("ok"))
        elif "hang" in step:
            steered(until_interrupt=True)
            return
    result()


def turn(text):
    init()
    if text.startswith("script "):
        scripted(json.loads(text[len("script "):]))
    elif "hello" in text:
        assistant([{"type": "text", "text": "Hi there"}])
        result()
    elif "run it" in text:
        inp = {"command": "touch made.txt", "description": "make a file"}
        assistant([{"type": "tool_use", "id": "toolu_1", "name": "Bash", "input": inp}])
        answer = ask("Bash", "toolu_1", inp)
        if answer.get("behavior") == "allow":
            open("made.txt", "w").write("made\n")
            tool_result("toolu_1", "ok")
        else:
            tool_result("toolu_1", answer.get("message", "denied"), True)
        assistant([{"type": "text", "text": "done"}], 2)
        result()
    elif "edit it" in text:
        path = os.path.join(os.getcwd(), "notes.txt")
        inp = {"file_path": path, "old_string": "one", "new_string": "two"}
        assistant([{"type": "tool_use", "id": "toolu_2", "name": "Edit", "input": inp}])
        answer = ask("Edit", "toolu_2", inp)
        if answer.get("behavior") == "allow":
            before = open(path).read()
            open(path, "w").write(before.replace("one", "two"))
            tool_result("toolu_2", "The file has been updated.", False,
                        {"filePath": path, "oldString": "one", "newString": "two", "originalFile": before})
        else:
            tool_result("toolu_2", answer.get("message", "denied"), True)
        result()
    elif "task it" in text:
        assistant([{"type": "tool_use", "id": "toolu_t", "name": "Task", "input": {
            "description": "Find tests", "subagent_type": "Explore", "prompt": "Find the tests and make sub.txt"}}])
        inp = {"command": "touch sub.txt"}
        assistant([{"type": "tool_use", "id": "toolu_s1", "name": "Bash", "input": inp}], 2, "toolu_t")
        answer = ask("Bash", "toolu_s1", inp)
        if answer.get("behavior") == "allow":
            open("sub.txt", "w").write("sub\n")
            tool_result("toolu_s1", "ok", parent="toolu_t")
        else:
            tool_result("toolu_s1", answer.get("message", "denied"), True, parent="toolu_t")
        assistant([{"type": "text", "text": "Found 3 tests."}], 3, "toolu_t")
        tool_result("toolu_t", "Found 3 tests.")
        assistant([{"type": "text", "text": "The helper found 3 tests."}], 4)
        result()
    elif "todo" in text:
        assistant([{"type": "tool_use", "id": "toolu_3", "name": "TodoWrite", "input": {"todos": [
            {"content": "Read", "status": "completed", "activeForm": "Reading"},
            {"content": "Write", "status": "in_progress", "activeForm": "Writing"}]}}])
        tool_result("toolu_3", "Todos have been modified")
        result()
    elif "bad question" in text:
        inp = {"text": "which?"}
        assistant([{"type": "tool_use", "id": "toolu_q", "name": "AskUserQuestion", "input": inp}])
        answer = ask("AskUserQuestion", "toolu_q", inp)
        tool_result("toolu_q", answer.get("message", ""), True)
        assistant([{"type": "text", "text": "denied: " + answer.get("message", "")}], 2)
        result()
    elif "question" in text:
        inp = {"questions": [
            {"question": "Which database?", "header": "Database", "multiSelect": False,
             "options": [{"label": "Postgres", "description": "relational"}, {"label": "Redis", "description": "fast"}]},
            {"question": "Which features?", "header": "Features", "multiSelect": True,
             "options": [{"label": "Auth", "description": ""}, {"label": "Search", "description": ""},
                         {"label": "Billing", "description": ""}]}]}
        assistant([{"type": "tool_use", "id": "toolu_q", "name": "AskUserQuestion", "input": inp}])
        answer = ask("AskUserQuestion", "toolu_q", inp)
        if answer.get("behavior") == "allow":
            answers = answer["updatedInput"].get("answers", {})
            same = answer["updatedInput"].get("questions") == inp["questions"]
            said = "; ".join("%s=%s" % (k, v) for k, v in answers.items())
            tool_result("toolu_q", "User has answered your questions: " + said)
            assistant([{"type": "text", "text": "answers: " + said + (" (questions kept)" if same else "")}], 2)
        else:
            tool_result("toolu_q", answer.get("message", ""), True)
            assistant([{"type": "text", "text": "denied: " + answer.get("message", "")}], 2)
        result()
    elif "plan" in text:
        inp = {"plan": "1. Read\n2. Write"}
        assistant([{"type": "tool_use", "id": "toolu_4", "name": "ExitPlanMode", "input": inp}])
        answer = ask("ExitPlanMode", "toolu_4", inp)
        tool_result("toolu_4", answer.get("message", ""), answer.get("behavior") != "allow")
        result()
    elif "broke" in text:
        out({"type": "assistant", "uuid": "u9", "session_id": session, "error": "billing_error",
             "message": {"id": "msg_9", "model": "<synthetic>", "role": "assistant",
                         "content": [{"type": "text", "text": "Credit balance is too low"}],
                         "usage": {"input_tokens": 0, "output_tokens": 0}}})
        out({"type": "result", "subtype": "success", "is_error": True, "result": "Credit balance is too low",
             "session_id": session, "num_turns": 1, "usage": {"input_tokens": 0, "output_tokens": 0}})
    elif "die" in text:
        sys.stderr.write("something broke\n")
        sys.exit(3)
    elif "report later" in text:
        assistant([{"type": "text", "text": "Started it"}])
        result()
        import time
        time.sleep(1)
        out({"type": "system", "subtype": "task_notification", "task_id": "b7", "status": "completed",
             "summary": "Background command finished"})
        init()
        assistant([{"type": "text", "text": "The report came in"}], 2)
        result()
    elif "background" in text:
        assistant([{"type": "tool_use", "id": "toolu_9", "name": "Bash", "input": {"command": "sleep 60"}}])
        while True:
            msg = read()
            if msg is None:
                sys.exit(0)
            if msg.get("type") != "control_request":
                continue
            req = msg["request"]
            moved = req.get("subtype") == "background_tasks" and req.get("tool_use_id") == "toolu_9"
            out({"type": "control_response", "response": {"subtype": "success", "request_id": msg["request_id"],
                                                          "response": {"backgrounded": moved}}})
            if moved:
                break
        tool_result("toolu_9", "Command running in background with ID: b1")
        assistant([{"type": "text", "text": "It runs in the background"}], 2)
        result()
    elif "steer late" in text:
        assistant([{"type": "text", "text": "Almost done"}])
        heard = steered()
        result()
        taken = take()
        init()
        assistant([{"type": "text", "text": "heard: " + heard}], 3)
        result()
        for uuid, _ in taken:
            lifecycle(uuid, "completed")
    elif "steer stop" in text:
        assistant([{"type": "tool_use", "id": "toolu_8", "name": "Bash", "input": {"command": "sleep 1"}}])
        steered(until_interrupt=True)
    elif "steer" in text:
        assistant([{"type": "tool_use", "id": "toolu_8", "name": "Bash", "input": {"command": "sleep 1"}}])
        heard = steered()
        tool_result("toolu_8", "slept")
        taken = take()
        assistant([{"type": "text", "text": "heard: " + heard}], 2)
        result()
        for uuid, _ in taken:
            lifecycle(uuid, "completed")
    elif "stall" in text:
        assistant([{"type": "text", "text": "thinking"}])
        import time
        time.sleep(3600)
    else:
        assistant([{"type": "text", "text": "?"}])
        result()


while True:
    msg = read()
    if msg is None:
        if log is not None and os.path.exists(log + ".linger"):
            time.sleep(30)
        break
    if msg.get("type") == "control_request":
        sub = msg["request"].get("subtype")
        body = {}
        req = msg["request"]
        if sub == "initialize":
            body = {"models": [{"value": "default", "displayName": "Default (recommended)"},
                               {"value": "sonnet", "displayName": "Sonnet"},
                               {"value": "claude-fable-5-1[1m]", "displayName": "Fable"}]}
        elif sub == "set_model" and req.get("model") == "no-such":
            out({"type": "control_response", "response": {"subtype": "error", "request_id": msg["request_id"],
                                                          "error": "Model 'no-such' not found"}})
            continue
        elif sub == "set_model":
            model = req.get("model")
            body = {"model": model}
        elif sub == "mcp_status":
            body = {"mcpServers": servers()}
        elif sub == "mcp_authenticate" and req.get("serverName") != "linear":
            out({"type": "control_response", "response": {"subtype": "error", "request_id": msg["request_id"],
                                                          "error": "Server not found: " + req.get("serverName")}})
            continue
        elif sub == "mcp_authenticate":
            body = {"authUrl": "https://linear.example/authorize?state=s1", "requiresUserAction": True,
                    "callbackExpected": True, "redirectScheme": "localhost", "callbackPort": 50123}
        out({"type": "control_response", "response": {"subtype": "success", "request_id": msg["request_id"],
                                                      "response": body}})
        if sub == "interrupt":
            out({"type": "result", "subtype": "error_during_execution", "is_error": True, "session_id": session})
    elif msg.get("type") == "user":
        content = msg["message"]["content"]
        turn(content if isinstance(content, str) else json.dumps(content))
