# Backend AgentScope: chi phí và những gì AgentScope đã có sẵn

> Bản tiếng Anh (agent đọc): [agentscope-harness.md](agentscope-harness.md). Sửa bản nào thì sửa cả bản kia trong cùng commit.

Agent riêng của Lotuspad (backend AgentScope, `lotus.agent.scope`) là `HarnessAgent` của AgentScope Java 2.0.5
bọc một `ReActAgent`, chạy với các tool của ta. Ta giữ AgentScope và dùng nhiều tính năng của nó hơn. Mỗi thay đổi được đo bằng chi phí
của từng request.

## Quyết định (2026-12-04)

- **Đo trước.** `TokenBench` nằm trong test của lotus-agent và chỉ chạy khi bật `-Dlotus.tokenBench=true`.
  - Nó chạy backend với một server giả của Messages API của Anthropic, trên địa chỉ loopback.
  - Server ghi lại từng request và trả lời theo một kịch bản 8 bước trên bản sao của repo này: liệt kê thư mục,
    hai lần tìm, hai lần đọc nguyên file, một lần sửa, một lệnh và một câu trả lời.
  - Kết quả ghi ra `target/token-bench.md`: kích thước từng request, phần system prompt, tool và kết quả tool,
    lượng cache đọc và ghi, và lượng input tính tiền. Ghi cache tính 1,25, đọc cache tính 0,1, và cứ 4 ký tự tính
    là một token.
  - Mọi thay đổi sau này đều đo theo cùng cách.
- **Bật prompt cache cho mọi model** (2026-12-04, `Caching`). Nhà cung cấp nào cũng cache phần đầu prompt mà nó
  vừa thấy; khác nhau ở chỗ request phải ghi gì để được cache:
  - `MARKS`: Anthropic, OpenRouter, và gateway tương thích OpenAI nào phục vụ model Claude chỉ cache tới các dấu
    `cache_control`. Ta đặt `GenerateOptions.cacheControl(true)`: formatter Anthropic của AgentScope đánh dấu system
    prompt (tool đứng trước system prompt nên được cache cùng) và message mới nhất; formatter OpenAI đặt cùng các dấu
    đó lên từng phần nội dung.
  - `KEYED`: API của chính OpenAI tự cache và đưa các request có cùng `prompt_cache_key` vào một cache; mỗi request
    mang khóa của thư mục (`Caching.key`: `lotus-` và 16 chữ số hex của SHA-256 đường dẫn, nên tên thư mục không rời
    khỏi máy).
  - `AUTOMATIC`: DeepSeek, Groq, server chạy local, và các backend tự chạy vòng lặp (Codex, Claude Code) tự cache
    phần đầu lặp lại mà không cần ghi gì.
  Trong mọi trường hợp phần đầu prompt giữ nguyên từ bước này sang bước sau. `CachingLawsTest` kiểm tra body mà một
  server giả nhận được cho từng loại.
- **Kết quả tool là text thô.** Converter mặc định của AgentScope ghi `String` của tool thành chuỗi JSON.
  - Mọi xuống dòng, tab và dấu nháy đều bị escape. Việc này tốn token và làm `old_string` chép từ kết quả đọc khó
    khớp hơn.
  - Mọi tool của ta giờ khai báo `converter = PlainText.class`.
  - `Agents.PLAIN` liệt kê các tool này, nên chỉ kết quả của tool khác (ví dụ tool của MCP server) mới được bỏ
    dấu nháy trước khi hiện lên thẻ.
- **Mọi giới hạn đều báo phần bị bỏ.**
  - Mỗi file hướng dẫn trong prompt tối đa `Agents.MAX_RULES`, tức 32.000 ký tự, khoảng 8.000 token.
  - File hướng dẫn trong thư mục con tối đa `ProjectTools.MAX_RULES`, tức 16.000 ký tự.
  - Cả hai được cắt sau một dòng trọn vẹn, kèm ghi chú
    `[Cut: lines 1-n of m shown. Read the rest with read_file, path p, offset n+1.]`. Phần cắt do `Cut` làm; đây
    là một giá trị thuần, có các luật trong `CutLawsTest`. Trước đây file bị cắt giữa câu mà không báo gì.
  - `read_file` trả tối đa `MAX_READ`, tức 50.000 ký tự, và luôn ghi rõ các dòng đã hiện cùng chỗ đọc tiếp.
  - `grep_files` dừng ở 200 kết quả hoặc 20.000 ký tự và có báo. Dòng khớp dài hơn 300 ký tự thì bị cắt.

## Nén hội thoại chạy nền (2026-12-04)

- **Khi nào.** Một lượt kết thúc với context đã tới ngưỡng của model thì hội thoại được tóm tắt: 40% với model mạnh,
  80% với model khác (`lotus.agent.CompactAt`). Model mạnh nhận theo tên: `opus`, `fable`, `o1`, `o3`, `pro`,
  `ultra`, họ `gpt-5` và `grok-4`, trừ khi có một từ làm nó nhẹ: `mini`, `nano`, `lite`, `flash`, `haiku`, `fast`,
  `small`, `instant`, `turbo`. Model mạnh đọc context dài tốt nhưng mỗi bước tốn nhất, nên được tóm tắt sớm. Cả hai
  ngưỡng là cài đặt (Settings, trang agent; `agent.compactStrong` và `agent.compactOther` trong prefs), từ 10 đến
  95. Không biết cửa sổ context thì không nén.
- **Chạy nền.** Bản tóm tắt là một lần gọi không có tool (`AgentPort.summarize`), chạy trong khi phiên vẫn tiếp tục;
  không gì phải chờ nó. Nó bao gồm các mục tới lúc được yêu cầu, không bao giờ gồm các steer chưa được đọc.
- **Người dùng chọn.** Khi xong, một thẻ trong chat báo điều đó, kèm tỉ lệ context, kích thước bản tóm tắt, và các
  nút Use the summary, Keep the full conversation, Read the summary. Bản tóm tắt người dùng tự yêu cầu (Compact
  Conversation, `/compact`) được đưa vào ngay. Bản được đưa vào nằm đúng chỗ hội thoại đứng lúc nó được yêu cầu
  (`Session.summedUp`), nên những gì nói sau đó vẫn đứng sau nó; model quên phiên và phần replay bắt đầu từ bản tóm
  tắt. Bản tóm tắt chỉ được đưa vào khi phiên đang rảnh và khi các mục nó bao gồm vẫn là các mục đầu của phiên (rewind
  thì bỏ nó). Nếu giữ hội thoại đầy đủ: không đề nghị lại cho tới khi context tăng thêm 10% cửa sổ
  (`Compaction.STEP`). Tới 95% (`FORCE`) thì bản tóm tắt đang chờ được đưa vào mà không hỏi.
- **Đổi ý.** Giữ hội thoại đầy đủ thì bản tóm tắt vẫn nằm sẵn, trong một thẻ nhỏ dưới hội thoại với Use the summary
  và Read the summary (`Declined.kept`); nút đóng của thẻ bỏ nó đi. Bản tóm tắt cuối cùng đã đưa vào có nút Go back
  to the full conversation khi phiên rảnh (`Compaction.undo`): nó rời khỏi transcript, model quên phiên lần nữa nên
  request kế tiếp replay hội thoại không có nó, và nó lại nằm sẵn như khi người dùng chọn giữ hội thoại, không có
  bản tóm tắt mới trước khi context vượt ngưỡng của model thêm một bước.
- **Thuần.** `lotus.pad.Compaction` là máy trạng thái (`Idle`, `Running`, `Ready`, `Declined`), các luật nằm trong
  `CompactionLawsTest`; luật của ngưỡng nằm trong `CompactAtLawsTest`.

## Một request mang theo những gì (2026-12-04)

View context (palette: Show What a Request Carries; popover của vòng context: What it carries) là một bảng liệt kê
mọi thứ một tin nhắn mang theo, chia nhóm: system prompt, hướng dẫn, memory, skill, subagent, slash command, tool,
MCP server, plugin và hook, và hội thoại. Mỗi dòng ghi nguồn, lúc được gửi (mọi request, chỉ request kế tiếp, khi
agent đọc nó, không bao giờ) và khoảng bao nhiêu token (4 ký tự một token). `lotus.agent.Context` là giá trị (luật
trong `ContextLawsTest`: các nhóm không mất phần nào, tổng chỉ tính phần đã đo và được gửi). Theo backend:

- AgentScope (`Agents.carried`): đo từ đúng những gì nó gửi: prompt của harness, file hướng dẫn của người dùng và
  của project như đã cắt, danh sách skill và subagent, schema từng tool, tool của từng MCP server (biết được khi
  kết nối), hook; phần thân skill, hướng dẫn thư mục con và các command tự viết được ghi là đọc khi dùng. Memory:
  không có, và bảng nói rõ như vậy.
- Claude Code (`ClaudeCode.context`): các file memory của nó (`~/.claude/CLAUDE.md`, `CLAUDE.md` của project,
  `.claude/CLAUDE.md`, `CLAUDE.local.md`) kèm kích thước, và các tên mà dòng `system/init` liệt kê (tool, MCP server
  kèm trạng thái, slash command, agent, skill, plugin; `ClaudeEvents.Listed`). Prompt và schema là của riêng nó nên
  không đo được, và tổng ghi rõ đó là cận dưới.
- Codex (`Codex.context`): `$CODEX_HOME/AGENTS.md`, `AGENTS.md` của project, và các MCP server mà `config.toml` của
  nó khai báo.

Phiên thêm bản tóm tắt gần nhất, hội thoại từ đó tới giờ (ghi rõ là được gửi lại khi model đã quên), các steer chưa
được đọc và các ảnh mà request mới nhất nhắc tới.

## Số đo

Cùng một kịch bản, trước và sau (`TokenBench`, 2026-12-04):

| | Token input qua 8 request | Tính tiền như | Hướng dẫn mỗi request | Kết quả tool bị bọc nháy |
|---|---|---|---|---|
| Trước | 310.607 | 310.607 | 10.409 | 7/7 |
| Sau | 201.062 | 66.937 | 7.845 | 0/7 |

Phiên này rẻ hơn 4,6 lần. Phần lớn chi phí còn lại đến từ hai lần đọc nguyên file mà kịch bản yêu cầu. Model thật
sẽ đọc từng phần.

## AgentScope 2.0.5 đã có những gì

`agentscope-harness` đã có trong dependency từ trước khi code của ta dùng tới. `HarnessAgent` của
nó bọc một `ReActAgent`: cùng luồng sự kiện `stream`, cùng `RequireUserConfirmEvent` cho việc duyệt. Nó thêm các
middleware, và mỗi phần có thể tắt riêng (`disableCompaction()`, `disableFilesystemTools()`, ...).

| Của ta | Của AgentScope |
|---|---|
| `Replay` và cơ chế nén riêng (`AgentPort.summarize`) | `CompactionMiddleware` (`CompactionConfig`): chạy khi chạm cửa sổ context của model trừ 20.000 token, giữ phần đuôi, tỉa kết quả tool cũ trước, có thể dùng model riêng |
| Không xử lý kết quả quá lớn | `ToolResultEvictionMiddleware`: kết quả trên 80.000 ký tự được ghi vào workspace; model chỉ nhận 2.000 ký tự đầu, 2.000 ký tự cuối và đường dẫn để đọc |
| `Agents.prompt` đọc AGENTS.md hoặc CLAUDE.md | `WorkspaceContextMiddleware`: AGENTS.md, MEMORY.md và knowledge của workspace, có ngân sách token cho memory |
| Không có memory | `MemoryConfig`: ghi nhớ theo ngày, gộp vào MEMORY.md; có tool `memory_search`, `memory_get`, `memory_save` |
| `SkillFiles` và tool `skill` | `HarnessSkillMiddleware` và các kho skill |
| Tool `task`, `Skills.AgentDef` | `SubagentsMiddleware`, `task` và `task_output`, chạy nền |
| `todo_write` | `enableTaskList()` |
| Plan mode bằng cách từ chối thao tác ghi | `PlanModeMiddleware` với `plan_enter`, `plan_write`, `plan_exit` |
| `McpServers` và `Agents.connect` | `tools.json` và `McpServerRegistrar` |
| Phiên chỉ được ghi bởi `SessionCodec` | `TranscriptStore` và `AgentStateStore`: lưu đúng những gì model đã thấy, theo từng phiên |
| `Resilient` | `maxRetries`, `fallbackModel` |

Cách AgentScope sắp xếp dữ liệu:

- **Workspace** (mặc định `.agentscope/workspace`) chứa AGENTS.md, MEMORY.md, `memory/`, `skills/`, transcript
  và các kết quả tool quá lớn được ghi ra.
- **Project** là lớp thứ hai nằm dưới workspace
  (`LocalFilesystemSpec.project(path).projectWritable(true)`, `ProjectAwareOverlay`).
  - Khi đọc: tìm trong workspace trước, rồi đến project.
  - Khi ghi: ghi vào project.

## Chạy trên HarnessAgent (2026-12-04)

Agent của Lotuspad được dựng bằng `HarnessAgent` (`lotus.agent.scope.Harness`), lớp bọc chính `ReActAgent` cũ.
Ta lấy ba thứ của harness; phần còn lại vẫn là của Lotuspad.

Những gì builder cần, đọc từ mã nguồn 2.0.5:

- Mọi phần đều tắt trừ ba thứ đó: tool file, shell và web của nó (`disableFilesystemTools`, `disableShellTool`,
  `disableWebTools`; tool của ta mang checkpoint, hooks, kiểm tra của language server và luật quyền), memory
  (`disableMemoryTools`, `disableMemoryHooks`), transcript, context của workspace, mở rộng `@path`, skills,
  subagent, `tools.json`, middleware nén của nó, và tracing (`enableAgentTracingLog(false)`; mặc định bật).
- Tool `wait_async_results` luôn được đăng ký và tốn 376 token mỗi request; ta gỡ nó sau `build()`.
  `InboxMiddleware` không tắt được, và không có gì để đọc.
- Luôn truyền một state store: không có thì agent ghi vào `~/.agentscope/state`
  (`disableSessionPersistence()` không làm gì).
- Workspace là `~/.lotuspad/agent/<Caching.key(root)>`, không bao giờ nằm trong project; project là lớp dưới chỉ
  đọc (`LocalFilesystemSpec.project(root).projectWritable(false)`) và isolation scope là `AGENT`, nên đường dẫn của
  harness không có tiền tố người dùng. Với `projectWritable(true)`, transcript của nó bị ghi vào thư mục project,
  khớp với các file log thấy trong project khi thử `HarnessAgent` lần đầu.
- `build()` chép toolkit: tool MCP được đăng ký trước đó, và `Agents.connect` dựng lại sau.

Ba thứ ta lấy:

1. **Model nhớ hội thoại** (`Memories`). Hội thoại của mỗi phiên là `JsonFileAgentStateStore` của AgentScope trong
   `~/.lotuspad/agent/state`, đặt tên theo key của phiên: tên file Lotuspad lưu phiên đó, giống nhau ở mọi lần
   mở app. Khởi động lại, đổi model hay effort, hay agent của một thư mục bị bỏ khi vượt `ScopeAgents.MAX_FOLDERS`
   giờ đều để lại cho model đúng hội thoại cũ, kể cả kết quả tool; trước đây, khởi động lại chỉ trả về tối đa
   40.000 ký tự văn bản, mỗi tool chỉ còn tên và kết quả, còn các trường hợp kia mất hội thoại mà không báo.
   `AgentPort.run` nhận key và, khi Lotuspad cho rằng model đã quên, cả bản replay; agent chỉ gửi replay khi nó không
   nhớ gì dưới key đó (`Memories.message`), nên hội thoại không bao giờ tới model hai lần. Quên (rewind, nhận hoặc bỏ
   một bản tóm tắt, một lượt mà Stop phải cắt) chuyển key sang generation mới, ghi trong
   `~/.lotuspad/agent/forgotten/<key>`, và xoá các generation cũ: lượt bị cắt mà ghi muộn thì ghi vào chỗ không ai
   đọc, và hội thoại đã quên vẫn bị quên sau khi khởi động lại. Xoá một phiên xoá luôn những gì nó lưu
   (`AgentPort.discard`). Request mới trong một phiên còn đang hỏi (Lotuspad bị thoát, hoặc Stop) sẽ từ chối các
   lời gọi chưa được trả lời trước (`Agents.UNANSWERED`); không có bước này agent từ chối mọi request sau đó. Dòng
   lệnh không giữ gì giữa các lần chạy. Codex và Claude Code không đổi: chúng nhận replay.
2. **Kết quả lớn rời khỏi context** (`ToolResultEvictionMiddleware`). Kết quả tool trên `Harness.EVICT_AT`, 32.000
   ký tự, được ghi vào `<workspace>/large_tool_results/lotus/<call>-<hash>`; model đọc 2.000 ký tự đầu, 2.000 ký tự
   cuối và đường dẫn. Ngưỡng này cao hơn mọi thứ tool của ta trả về với tham số mặc định (`execute` 30.000,
   `grep_files` 20.000, `web_fetch` 20.000; `read_file` không bao giờ bị evict), nên thứ rời đi là kết quả của MCP
   server, trang lấy với `max_chars` lớn hơn, đuôi 64 K của lệnh nền, câu trả lời dài của subagent. `read_file` đọc
   `large_tool_results/...` từ workspace khi project không có file đó, và không đọc gì khác ngoài project. Thẻ tool
   trong chat vẫn hiện đủ output.
3. **Chốt chặn cho một lượt vượt cửa sổ** (`WindowGuard`). Trước một bước mà request sẽ chạm `Harness.guardAt`
   token, `ConversationCompactor` của AgentScope tóm phần hội thoại tới bước đó thành một message và giữ các bước
   gần nhất (2.000 tới 8.000 token), không flush memory và không ghi gì; chat có báo (`Agents.GUARDED`). Ngưỡng là
   phần của model (`CompactAt`) trong cửa sổ hoặc dưới cửa sổ 20.000, lấy số lớn hơn, và không có khi chưa biết
   cửa sổ, nên nó không bao giờ chạy ở chỗ mà đề nghị tóm tắt lúc hết lượt của Lotuspad đã lo. Nó đếm như
   `CompactAt` đếm: số token backend báo cho request trước, cộng phần mới thêm từ đó, 4 ký tự một token.
   `CompactionMiddleware` của AgentScope không được dùng: nó chỉ đếm hội thoại, 2,5 ký tự một token, nên khi một
   token là 4 ký tự thì ngưỡng mặc định (cửa sổ trừ 20.000) rơi vào khoảng 56% của cửa sổ 200.000 token, dưới mức
   80% mà Lotuspad đề nghị tóm tắt; phần cứu khi tràn context chỉ chạy qua `call()`, không qua `streamEvents()`; và bước prune của nó viết
   lại kết quả cũ sau vài bước.

Bước prune vẫn được đo (kịch bản 28 bước gồm 18 lần `grep_files` rộng và 8 lần liệt kê, có tính cache mark): nó giảm
input gửi đi từ 1.909.977 xuống 1.096.403 token nhưng tăng input bị tính tiền từ 310.852 lên 374.707, vì mỗi lần
prune viết lại cache từ kết quả đầu tiên bị prune (khoảng 30.000 token ghi với giá 1,25 mỗi lần). Nó tắt.

`TokenBench` (8 bước): 7.871 token system và 1.827 token tool mỗi request, trước và sau cả bốn bước
(`wait_async_results` lẽ ra thêm 376). Input bị tính tiền là 67.655 token lúc đầu, rồi 67.690, 67.694, 67.658 và
67.718; kịch bản đọc chính file của repo này nên tổng xê dịch chút ít theo chúng, và không kết quả nào đủ lớn để rời
context hay chạm gần cửa sổ.

Không lấy, và vì sao:

- Memory (`MEMORY.md`, tool của nó, flush sau mỗi lần gọi): là tính năng mới, gọi model sau mỗi lượt; cần cách để
  người dùng xem và duyệt những gì được giữ.
- `WorkspaceContextMiddleware`: nó nhắc tên tool Lotuspad không có, đưa session id vào system prompt và không có
  thông báo cắt của `Cut`; giữ `Agents.prompt`.
- Skills, subagent, plan mode, task list và `tools.json` của AgentScope: bản của ta mang luật quyền, sự kiện mà chat
  hiển thị và cài đặt của người dùng; mỗi thứ là một thay đổi riêng với test riêng.
- `Replay` ở lại cho những gì store không có: phiên lưu trước thay đổi này, rewind và tóm tắt, Codex và Claude Code.

Còn mở:

- Phiên chuyển từ Codex hay Claude Code về agent của Lotuspad trong cùng một lần mở app không được gửi các lượt nó
  bỏ lỡ; như trước, agent chỉ có những gì nó được kể.
- Sau một lượt mà Stop phải cắt, model bắt đầu lại từ đầu như trước, chat có ghi chú; Lotuspad không gửi replay
  lúc đó.

## Chưa làm

- Codex và Claude Code chạy vòng lặp riêng và tự cache; cơ chế nén của Lotuspad và view context có tác dụng với
  chúng, còn các giới hạn token thì không.
- Kích thước trong view context là ước lượng (4 ký tự một token), không phải số đếm của tokenizer; số đếm thật của
  model vẫn nằm ở vòng context.
