# Claude Code làm backend cho agent

> Bản tiếng Anh: [claude-code-backend.md](claude-code-backend.md). Đổi bản này thì đổi bản kia trong cùng commit.

Lotuspad có thể chạy agent trên công cụ dòng lệnh Claude Code (`claude`) của Anthropic, để người có gói Claude (Pro, Max) dùng nó theo cách Anthropic cho phép. Anthropic không cho ứng dụng bên thứ ba đăng nhập bằng tài khoản Claude.ai hay dùng token OAuth của nó. Lotuspad không bao giờ đọc token đó. Nó khởi chạy chương trình `claude` mà người dùng đã cài và đã đăng nhập (`claude auth login`), và Claude Code tự gọi model. Đây là backend thứ ba, bên cạnh `ReActAgent` của AgentScope với các tool riêng của Lotuspad và Codex của OpenAI.

## Cấu trúc

| Thành phần | Ở đâu | Loại |
|---|---|---|
| `ClaudeEvents` | `lotus.agent.claude` | bộ đọc thuần: một dòng stream-json thành các sự kiện |
| `Control` | `lotus.agent.claude` | codec thuần cho giao thức điều khiển (câu hỏi, câu trả lời, chế độ, ngắt) |
| `ClaudeCode` | `lotus.agent.claude` | engine: một tiến trình cho mỗi phiên, các luồng đọc của nó, trạng thái của lượt |
| `AgentSettings.Provider.CLAUDE_CODE` | `lotus.agent.scope` | lưu trong `agent.properties` dưới dạng `provider=claude_code` |
| `ScopeAgents` | `lotus.pad` | `AgentPort` chuyển phiên sang `ClaudeCode` khi nhà cung cấp là Claude Code |
| Settings, trang Model | `lotus.pad` | nhà cung cấp, việc đăng nhập, model và effort |

Mô hình phiên (`lotus.agent.Session`) chỉ thấy `AgentEvent`. Không có gì từ JSON của Claude Code đi tới nó.

## Tiến trình

Mỗi phiên Lotuspad giữ một tiến trình sống lâu:

```
claude -p --input-format stream-json --output-format stream-json --verbose \
       --permission-prompts host --permission-mode <mode> [--model <m>] [--effort <e>] [--resume <id>]
```

Một yêu cầu là một dòng ở đầu vào, `{"type":"user","message":{"role":"user","content":"..."}}`. `ClaudeCode.run` đọc đầu ra tới dòng `result` của lượt hoặc tới một câu hỏi, rồi trả về. Không khởi chạy tiến trình mới cho mỗi lượt.

Không bao giờ truyền `--bare`. Cờ đó bỏ qua đăng nhập OAuth và đòi `ANTHROPIC_API_KEY`.

Dòng `system/init` mang `session_id` của Claude Code. Khi tiến trình kết thúc (Stop, bị sập, đổi model, effort hay thư mục), yêu cầu kế tiếp khởi chạy lại nó với `--resume <session_id>`, nên Claude Code giữ được cuộc hội thoại. Đổi chế độ thì gửi tới tiến trình đang chạy dưới dạng control request `set_permission_mode`. `forget` (sau khi rewind hay compact) bỏ id đi, và yêu cầu kế tiếp bắt đầu một phiên Claude Code mới.

Qua một lần khởi động lại Lotuspad thì id không được giữ. Phiên mở lại nhận bản phát lại cuộc hội thoại của Lotuspad (`lotus.agent.Replay`), như các backend khác. Nếu resume cả phiên riêng của Claude Code nữa thì cuộc hội thoại sẽ đặt trước model hai lần.

## Mỗi dòng nghĩa là gì

`ClaudeEvents.parse(line, root)` không bao giờ ném lỗi. Kiểu lạ, trường lạ hay trường có hình dạng khác đều không mang nghĩa gì (các luật trong `ClaudeEventsLawsTest`).

| Dòng | Sự kiện |
|---|---|
| `system/init` | `Started(session_id, model)` |
| các dòng `system` khác (hook của người dùng, trạng thái) | không có |
| `assistant` text, thinking | `Text`, `Thinking`, mỗi block một cái, id `uuid:index` |
| `assistant` tool_use | `ToolCall` theo tên tool của Lotuspad, `path` tương đối với thư mục |
| `assistant` TodoWrite | `Todos` (thẻ kế hoạch), không có thẻ tool |
| `assistant` ExitPlanMode | kế hoạch của nó thành `Text` |
| `assistant` usage | `Usage(input + cache creation + cache read, 0)` |
| `assistant` có model `<synthetic>` | không có: lời của chính Claude Code về một lỗi API |
| `user` tool_result | `ToolResult` (`is_error` là FAILED); `tool_use_result.originalFile` cho `Edited`, nội dung file trước khi sửa |
| `result` | `Done(số token đầu ra)`, hoặc `Failed("Claude Code: " + result)` khi `is_error` |
| `control_request` can_use_tool | `Asked` |
| `control_cancel_request` | `Cancelled` |
| `control_request` khác | `Request`, runner từ chối nó |
| `control_response` | `Answered` |

Tên tool: `Read` là `read_file`, `Write` là `write_file`, `Edit` và `NotebookEdit` là `edit_file`, `MultiEdit` là `multi_edit`, `Bash` là `execute`, `Grep` là `grep_files`, `Glob` là `glob_files`, `LS` là `list_files`, `WebFetch` là `web_fetch`, `WebSearch` là `web_search`, `Task` và `Agent` là `task`. `mcp__server__tool` thành `server.tool`. Input của Claude Code đã dùng đúng các khóa mà thẻ của Lotuspad đọc (`command`, `url`, `pattern`, `old_string`, `new_string`, `content`, `edits`), và `path` được thêm từ `file_path`.

Kết quả lỗi là lỗi. Với tài khoản dùng để kiểm tra, một yêu cầu kết thúc bằng một tin nhắn assistant từ model `<synthetic>` ghi "Credit balance is too low" (`"error":"billing_error"`, `"is_api_error_message":true`) và một dòng `result` có `is_error: true` cùng nội dung đó. Lotuspad không hiện câu trả lời nào và kết thúc lượt bằng thông báo lỗi "Claude Code: Credit balance is too low".

## Hỏi quyền

Với `--permission-prompts host`, Claude Code hỏi host trước một tool mà chế độ quyền của nó không cho phép. Giao thức là giao thức mà Claude Agent SDK dùng qua stdio. Nó được đọc từ file chạy 2.1.307 (schema của request và response và đoạn code ghi chúng ra). Không quan sát được một câu hỏi thật, vì tài khoản không còn credit.

```
claude → {"type":"control_request","request_id":"r1","request":{"subtype":"can_use_tool",
          "tool_name":"Bash","input":{"command":"ls"},"tool_use_id":"toolu_1",
          "display_name":..., "description":..., "permission_suggestions":[...], "blocked_path":...}}
host   → {"type":"control_response","response":{"subtype":"success","request_id":"r1",
          "response":{"behavior":"allow","updatedInput":{"command":"ls"},"toolUseID":"toolu_1"}}}
host   → ... "response":{"behavior":"deny","message":"The user did not allow this tool call.","toolUseID":"toolu_1"}
claude → {"type":"control_cancel_request","request_id":"r1"}
```

Host gửi request theo cùng cách (`initialize`, `set_permission_mode`, `interrupt`), và Claude Code trả lời bằng một `control_response`. Request mà host không phục vụ (`hook_callback`, `mcp_message`, `elicitation`) nhận `{"subtype":"error","request_id":...,"error":...}`. `ControlLawsTest` kiểm tra rằng câu hỏi và câu trả lời đọc lại được.

Runner làm gì với một câu hỏi:

1. `ExitPlanMode` bị từ chối: kế hoạch của nó đã là câu trả lời, và người dùng đổi chế độ trong Lotuspad. `AskUserQuestion` bị từ chối: model hỏi trong câu trả lời của nó.
2. Hỏi các luật của người dùng (`lotus.agent.Permissions`: mẫu lệnh, `edit:<glob>`, `fetch:<glob>`, `tool:<glob>`) với lời gọi theo tên của Lotuspad. Luật nào cho phép thì trả lời có ngay.
3. Nếu không, thẻ của lời gọi chuyển thành thẻ xin duyệt (`AgentEvent.Approval`) và `run` trả về. Allow, Always allow và Deny tới `ClaudeCode.answer`, nó ghi câu trả lời và đọc tiếp. Câu trả lời không quay về thành một tool DENIED.

## Chế độ

| Lotuspad | Claude Code | Chạy không cần hỏi |
|---|---|---|
| Plan | `plan` | đọc; kế hoạch được hiện ra và việc rời plan mode bị từ chối |
| Ask | `default` | đọc; sửa file, chạy lệnh và tải trang thì hỏi |
| Edits | `acceptEdits` | đọc và sửa file trong thư mục; lệnh và tải trang thì hỏi |
| Auto | `auto` | những gì bộ phân loại của Claude Code cho là an toàn; phần còn lại thì hỏi |

Các luật allow và deny riêng của Claude Code trong `~/.claude/settings.json` và `.claude/settings.json` của dự án áp dụng trước khi câu hỏi nào tới Lotuspad.

## Thay đổi, Review, checkpoint

Một lượt bắt đầu bằng việc nhìn thư mục (`FolderSnapshot`, nội dung trước của mỗi file được git theo dõi lấy từ `git stash create`). Sau mỗi kết quả của `Edit`, `Write`, `MultiEdit` hay `Bash`, thư mục được so lại, và mỗi file đã đổi thành một `FileChanged`, một lần cho mỗi nội dung mới. File mà git không theo dõi thì lần nhìn đó không có nội dung trước; `originalFile` trong kết quả của `Edit` hay `Write` cho nó. Vì vậy Review, danh sách thay đổi, Revert và checkpoint làm việc như với các backend khác.

## Settings

Trang Model có nhà cung cấp Claude Code. Dòng Account hiện điều `claude auth status` và `claude auth status --text` nói: "Signed in as ann@example.com (Ann's Org) with a Claude account", "Not signed in" kèm nút Sign in chạy `claude auth login` trong một tab terminal của Lotuspad, hoặc "Not installed" kèm Install in a terminal (`curl -fsSL https://claude.ai/install.sh | bash`; trên Windows là `powershell -ExecutionPolicy ByPass -c "irm https://claude.ai/install.ps1 | iex"`). Check again hỏi lại một lần nữa. Model để trống thì là model mặc định của Claude Code, một alias (`opus`, `sonnet`, `haiku`, `fable`) hoặc tên đầy đủ. Load models gửi `initialize` tới một `claude -p --no-session-persistence` sống ngắn và liệt kê `models` của nó (không gọi model nào). Effort là Low, Medium, High hoặc Extra high (`--effort low|medium|high|xhigh`). Ô chat hiện "Claude Code" cho model mặc định, cùng số token context và đầu ra lấy từ luồng.

## Những gì không áp dụng bên trong Claude Code

Claude Code chạy với các tool riêng của nó, nên những tính năng sau của Lotuspad không tới được nó:

- Các tool của Lotuspad (`ProjectTools`, `web_fetch` và luật chuyển hướng của nó, lệnh chạy nền, subagent `task` từ `~/.lotuspad/agents`).
- Lỗi của language server sau khi sửa và tool `diagnostics`. Sau này chúng có thể tới nó qua `--mcp-config` bằng một server MCP nhỏ.
- `~/.lotuspad/hooks.json`, `~/.lotuspad/mcp.json`, skill và lệnh gạch chéo của Lotuspad. Gõ một lệnh gạch chéo thì nó được gửi tới Claude Code dưới dạng văn bản.
- Ảnh nhắc tới dạng `@mock.png` không được đính kèm thành ảnh. Claude Code có thể đọc chúng bằng tool `Read` của nó.
- Câu trả lời tới từng tin nhắn một, không phải từng token (không dùng `--include-partial-messages`).

Những gì áp dụng là cấu hình Claude Code của người dùng: `~/.claude/settings.json`, các file `CLAUDE.md`, hook (các dòng `hook_started` và `hook_response` của chúng được đọc rồi bỏ qua), plugin, skill, agent và server MCP.

## Kiểm thử

- `ClaudeEventsLawsTest`: các dòng viết tay theo hình dạng ở trên, văn bản bất kỳ không bao giờ ném lỗi, dòng bị cắt hay đổi hình dạng không bao giờ ném lỗi, kiểu lạ không mang nghĩa gì, một tool_use và tool_result của nó là một lời gọi đã xong, kết quả lỗi là thông báo lỗi chứ không phải câu trả lời.
- `ControlLawsTest`: câu hỏi và câu trả lời đọc lại được, câu cho phép mang đúng input được hỏi, bảng chế độ.
- `ClaudeCodeTest`: một `claude` giả viết bằng Python (`lotus-agent/src/test/resources/fake_claude.py`) nói giao thức. Nó bao gồm một tiến trình cho mỗi phiên, câu hỏi được trả lời có và không, luật của người dùng trả lời trước, nội dung trước của file không được theo dõi, kế hoạch, kết quả lỗi, tiến trình chết và resume, Stop và model mới, `forget`, danh sách model và tài khoản.
- `AgentSettingsLawsTest`: cài đặt ghi ra rồi đọc lại được, có cả Claude Code.
- `ClaudeCodeSessionTest` (lotus-pad): Lotuspad headless trên `claude` giả. Một yêu cầu hiện thẻ của nó, câu xin duyệt được trả lời, file nằm trong Review, câu trả lời không để thư mục nguyên vẹn, lỗi hiện thành lỗi, và Settings cho biết ai đang đăng nhập.
- `ClaudeCodeRealTest`: chỉ chạy khi bật `-Dlotus.realClaude=true`. Nó gửi một yêu cầu haiku trong một thư mục tạm và giữ các dòng trong `lotus-agent/target/claude-real.jsonl`. Chạy ngày 2026-12-03 với Claude Code 2.1.307, nó kết thúc bằng "Claude Code: Credit balance is too low" mà không có câu trả lời, như ở trên.
