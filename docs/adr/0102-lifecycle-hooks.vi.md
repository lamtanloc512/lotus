# 102. Hook vòng đời của Claude Code cho agent riêng của Lotuspad

> Bản đọc tiếng Việt của [0102-lifecycle-hooks.md](0102-lifecycle-hooks.md). Sửa bản này thì sửa bản kia trong cùng commit.

- **Ngày:** 2026-12-08
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Agent riêng của Lotuspad (`lotus.agent.scope`) chỉ chạy một loại hook: một lệnh sau khi sửa một file khớp glob (`afterEdit` trong `~/.lotuspad/hooks.json`). Người dùng Claude Code đã có sẵn hook trong file settings: chặn lệnh, format file vừa sửa, thêm ngữ cảnh vào yêu cầu, bắt agent làm tiếp tới khi test qua. Cùng người dùng đó chạy agent của Lotuspad thì các hook ấy không làm gì.

## Quyết định

**Mô hình, tên gọi và schema của Claude Code.** `lotus.agent.Lifecycle` là hàm thuần. Nó đọc mục `hooks` của file settings như Claude Code đọc: theo từng event, mỗi event là các nhóm có `matcher` và danh sách `{"type": "command", "command", "timeout"}`. Các event là `PreToolUse`, `PostToolUse`, `UserPromptSubmit`, `SessionStart` và `Stop`. Event khác, hoặc hook loại `prompt` hay `http`, được ghi thành lỗi đọc và không chạy.

- **Matcher.** `""`, `*` hoặc bỏ trống thì khớp mọi tên. Matcher chỉ gồm chữ, số, `_`, `-`, dấu cách, `,` và `|` là danh sách tên khớp đúng. Matcher khác là biểu thức chính quy, tìm ở bất kỳ đâu trong tên. `SessionStart` khớp theo nguồn (`startup`, `resume`). `UserPromptSubmit` và `Stop` bỏ qua matcher.
- **Tên công cụ và input theo Claude Code.** `Lifecycle.toolName` và `toolInput` lo việc này, nên matcher và script viết cho Claude Code khớp đúng và đọc được đúng các trường:

| Lotuspad | Claude Code | Input |
|---|---|---|
| `execute` | `Bash` | `timeout` tính bằng mili giây |
| `start_background` | `Bash` | `run_in_background: true` |
| `execute_outside_sandbox` (ADR 0103) | `Bash` | `dangerouslyDisableSandbox: true` |
| `read_file`, `write_file`, `edit_file`, `multi_edit` | `Read`, `Write`, `Edit`, `MultiEdit` | `path` thành `file_path`, đường dẫn tuyệt đối |
| `list_files`, `glob_files`, `grep_files` | `LS`, `Glob`, `Grep` | `path` của `LS` là tuyệt đối |
| `web_fetch`, `web_search`, `todo_write`, `task`, `skill` | `WebFetch`, `WebSearch`, `TodoWrite`, `Task`, `Skill` | giữ nguyên |
| công cụ của MCP server `s` | `mcp__s__tool` | giữ nguyên |

  `lotusInput` đảo ngược `toolInput`, dùng cho `updatedInput` mà hook trả về.
- **Input.** Mỗi lệnh đọc JSON trên standard input gồm:
  - các trường chung: `session_id`, `transcript_path` (file Lotuspad giữ session, `~/.lotuspad/sessions/<launch>-<id>.session`, qua `Agents.transcripts` và `SessionStore.where`; theo định dạng riêng của Lotuspad, không phải JSONL của Claude Code; `""` khi session không được lưu), `cwd`, `permission_mode` (`default`, `acceptEdits`, `plan`, `bypassPermissions`), `hook_event_name`;
  - các trường riêng của event: `tool_name`, `tool_input`, `tool_use_id`, `tool_response` (chữ của kết quả); `prompt`; `source` và `model`; `stop_hook_active` và `last_assistant_message`.
- **Output, đọc như Claude Code** (`Lifecycle.reply`):
  - Exit 2 là chặn.
    - `PreToolUse`: lệnh gọi bị từ chối, standard error thành kết quả gửi cho model.
    - `UserPromptSubmit`: yêu cầu không được gửi.
    - `Stop`: agent làm tiếp.
    - `PostToolUse`: standard error tới model dưới dạng góp ý, vì công cụ đã chạy rồi.
    - `SessionStart`: chỉ hiện cho người dùng.
  - Với exit khác 2, một object JSON trên standard output sẽ quyết định. Các trường được đọc: `continue`, `stopReason`, `systemMessage`, `decision: "block"` kèm `reason`, và `hookSpecificOutput` gồm `permissionDecision` (`allow`, `deny`, `ask`; `defer` coi như không quyết định), `permissionDecisionReason`, `updatedInput`, `additionalContext`.
  - Chữ thường kèm exit 0 là ngữ cảnh cho model ở `UserPromptSubmit` và `SessionStart`.
  - Exit khác, quá thời gian, hay JSON đọc không được thì thành một dòng lỗi trong session và không quyết định gì.
- **Nhiều hook, một câu trả lời.** `Lifecycle.Reply` là một monoid. Khi gộp, quyết định mạnh nhất thắng (`deny` hơn `ask` hơn `allow`). Lý do, ngữ cảnh và các dòng hiển thị nối theo thứ tự. Chỉ cần một hook đòi dừng là dừng. Input thay thế lấy cái đầu tiên. Mọi lệnh khớp của một event chạy cùng lúc rồi gộp câu trả lời.
- **Timeout.** Đặt cho từng lệnh, tính bằng giây. Không đặt thì 600 giây, riêng `UserPromptSubmit` là 30 giây, như Claude Code. Lệnh quá giờ bị kill cùng những gì nó đã khởi động.
- **Dừng.** Mỗi lần chạy hook thuộc về một session. Dừng thì kill các lệnh hook của session đó cùng những gì chúng đã khởi động (`LifecycleHooks.stop`), và bên gọi bị ngắt khi đang chờ thì tự kill các lệnh của mình. Các lệnh gọi mà hook đang quyết định bị từ chối vì đã dừng, lượt chạy kết thúc như một lần dừng trong thời gian ân hạn, và model giữ nguyên hội thoại (không có "cut off").

**Nơi hook chạy.** `scope.LifecycleHooks` là engine. Mỗi lệnh chạy dưới login shell (giống `execute`), trong thư mục dự án, có biến `CLAUDE_PROJECT_DIR`. Mỗi lệnh chạy trên một virtual thread riêng, output giữ tối đa 64 KB cho mỗi luồng. Bên gọi chờ trên thread của agent, không bao giờ trên thread UI.

- **`PreToolUse` và `PostToolUse`: middleware `Gate`** (`onActing`). Nó bọc các lệnh gọi công cụ của mỗi bước, trước bước kiểm tra quyền của AgentScope, cho cả agent lẫn subagent:
  - lệnh gọi bị hook từ chối nhận lý do làm kết quả và không chạy;
  - lệnh được hook cho phép thì chạy không hỏi, ở mọi chế độ, trừ `execute_outside_sandbox`: "allow" không trả lời thay cho nó (`Agents.decision`, ADR 0103), thẻ của nó hiện ở mọi chế độ;
  - lệnh hook muốn hỏi thì hỏi người dùng ngay, theo đường duyệt của subagent (`askUser`). Kể cả ở Auto cũng hỏi, nên `ask` không bao giờ yếu hơn chế độ đang dùng;
  - `updatedInput` thay input của lệnh gọi trước khi quyết định bất cứ điều gì: session được hiện lại lệnh gọi với input mới (`AgentEvent.ToolCall` cùng id), nên thẻ mà người dùng trả lời cho thấy đúng thứ sẽ chạy.

  Lệnh gọi người dùng đã duyệt thì không qua cổng lần nữa. Sau mỗi bước, mỗi lệnh gọi đã chạy được báo cho `PostToolUse` kèm kết quả. Không có hook nào của hai event này thì middleware không thêm gì.
- **Ngữ cảnh cho model** (`additionalContext`, góp ý, chữ thường) đi vào một message `<system-reminder>` trước bước kế tiếp của model, qua middleware steering vốn đã thêm các lời nhắn chen ngang của người dùng.
- **`UserPromptSubmit` và `SessionStart`** chạy trước khi gửi yêu cầu, và những gì chúng thêm được gửi kèm. `SessionStart` chạy ở yêu cầu đầu tiên của một session trong một agent, với nguồn `startup`, hoặc `resume` khi model còn nhớ session đó. Yêu cầu bị chặn thì hiện một ghi chú và lượt chạy kết thúc mà không gửi gì.
- **`Stop`** chạy khi agent sắp kết thúc lượt (sau lời nhắc kế hoạch). Nếu bị chặn, `Stop hook feedback:` kèm lý do thành message kế tiếp, tối đa 10 lần mỗi yêu cầu. Từ lần thứ hai, `stop_hook_active` là true.
- **Trong session**, output của hook là ghi chú, dùng đúng câu chữ của Claude Code: `PreToolUse:Bash hook error: [lệnh]: lý do`, `PostToolUse:Edit hook feedback: …`, `Stop hook feedback: …`, `UserPromptSubmit operation blocked by hook`; `systemMessage` giữ nguyên.

- **`continue: false` kết thúc lượt**, từ bất kỳ event nào, như tài liệu của Claude Code. Ở `PreToolUse` nó đứng trước quyết định: lệnh gọi đó và các lệnh gọi khác của bước không chạy, mỗi cái nhận kết quả `A hook stopped the turn: <stopReason>`. Ở `PostToolUse` lệnh gọi đã chạy rồi. Người dùng thấy ghi chú đó, và lượt kết thúc như khi bấm dừng (`Agents.stop`, `Finished` với `stopped`), nên model không được gọi thêm. `UserPromptSubmit` không gửi gì; `Stop` để agent dừng.

Chưa làm:
- `updatedToolOutput` không được đọc: `PostToolUse` chạy sau khi AgentScope đã đưa kết quả vào bộ nhớ của model, và thay nó ở đó là một thay đổi riêng.
- `tool_response` là chữ của kết quả, không phải object riêng cho từng công cụ như ở Claude Code (`stdout`, `stderr`, `filePath`…), vì cần gõ kiểu kết quả của từng công cụ.

**Hook đến từ đâu: thiết lập dùng chung (ADR 0082).** Hook là một item, `Item.Kind.HOOK`, tên dạng `Event(matcher) lệnh`, payload là `Effective.Payload.Hook`.

- **Hook của Lotuspad** nằm trong mục `hooks` của `~/.lotuspad/hooks.json`, cạnh `afterEdit`.
- **Nhập từ Claude Code.** `Importer` đọc `~/.claude/settings.json` và chép từng hook dạng command vào `hooks.json` (`Lifecycle.put`, giữ nguyên mọi mục và hook khác như đã viết). Sau đó sổ ghi nhập không bao giờ nhập nó lần hai.
- **Hook nhập từ Claude Code cũng bật cho harness của Lotuspad** (`Ledger.defaults`). Các item khác khi nhập vào đều tắt cho harness này. Một hook đang canh lệnh của Claude Code thì phải canh agent của Lotuspad ngay từ hôm được nhập, không phải chờ người dùng tìm ra công tắc.
- **Hook riêng của dự án đã tin cậy**: `.claude/settings.json`, `.claude/settings.local.json` và `.lotuspad/hooks.json`, đọc trực tiếp với `Origin.PROJECT`. Mỗi file nằm trong sổ tin cậy (`ClaudeTrust` trên `ProjectSettings.TRUSTED`, nơi cũng chứa `.lotuspad/mcp.json`): được băm, và được hỏi trước mỗi lần chạy agent của Lotuspad hay Claude Code chừng nào nó còn nêu một lệnh chưa được tin cậy đúng như hiện có. `.lotuspad/hooks.json` của dự án vừa clone không chạy gì cho tới khi người dùng tin cậy nó, và file đã đổi kể từ đó thì được hỏi lại. Sandbox không ghi được file nào trong số đó (ADR 0103).
- **Công tắc theo từng provider.**
  - Agent của Lotuspad chạy các hook đang bật cho nó (`ScopeAgents.lifecycle`).
  - Claude Code nhận `settings.json` của chính nó, bỏ các hook đã tắt cho nó, thêm các hook đang bật cho nó mà không đến từ Claude Code (`SetupStore.claudeHooks`, `Lifecycle.edit`, giữ nguyên các loại hook khác như đã viết). Hook nhập từ Claude Code không bao giờ được trao ngược lại cho nó: hook người dùng xóa khỏi `~/.claude/settings.json` thì biến mất khỏi các lần chạy của Claude Code, còn bản của Lotuspad vẫn còn cho tới khi người dùng gỡ trong Settings. Việc nhập vẫn idempotent: sổ ghi nhập không chép lại hook đã xóa.
  - Codex đọc hook của chính nó; cột của nó không có công tắc.
- **`afterEdit` vẫn giữ.** Nó là một `PostToolUse` trên các công cụ sửa file, có glob đường dẫn và tham số `{file}`. Nó chạy như trước, ngay trong lệnh sửa, nên thay đổi do formatter của nó nằm trong kết quả của lệnh sửa.

**Luật** (`LifecycleLawsTest`, jqwik):

- `parse(render(cs))` là `cs` nhóm theo event;
- thêm một hook hai lần cũng như thêm một lần;
- `edit` chỉ bỏ đúng cái nó chọn và giữ mọi hook khác;
- `Reply.combine` có tính kết hợp, `EMPTY` là phần tử đơn vị;
- có một deny ở bất kỳ đâu thì quyết định gộp là deny;
- `lotusInput` đảo ngược `toolInput`;
- matcher dạng danh sách khớp đúng các tên của nó.

`LifecycleHooksTest` chạy script thật với agent thật:

- exit 2 từ chối lệnh sửa ở Auto và model nghe được lý do;
- `ask` làm Auto dừng lại hỏi, trả lời đồng ý thì lệnh sửa chạy;
- `allow` bỏ qua câu hỏi của chế độ Ask;
- `PostToolUse` đọc được `Edit` và `file_path` tuyệt đối;
- hook prompt chặn trước khi gọi model;
- ngữ cảnh lúc bắt đầu tới được model, và `Stop` chặn một lần thì agent làm tiếp;
- hook quá thời gian bị kill;
- hook `allow` trên `Bash` vẫn để `execute_outside_sandbox` cho thẻ của người dùng, ở Ask lẫn Auto;
- khi một hook hỏi và một hook khác đổi input, session hiện lệnh đã đổi và câu đồng ý chạy lệnh đó, không phải lệnh của model;
- Dừng giữa lúc một hook `PreToolUse` chạy chậm thì kill nó và các tiến trình con trong thời gian ân hạn, lệnh sửa không chạy, và hội thoại được giữ.

`ImportLawsTest` và `SetupStoreTest` kiểm phần nhập và công tắc, và rằng hook đã xóa ở Claude Code không được trao ngược lại trong khi lần nhập thứ hai không chép gì. `ClaudeTrustLawsTest` và `ProjectSettingsTest` kiểm `.lotuspad/hooks.json` và `.lotuspad/mcp.json` dưới sổ tin cậy.
