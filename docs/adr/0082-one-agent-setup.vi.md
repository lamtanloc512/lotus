# 82. Một bộ thiết lập agent cho mọi provider

> Bản tiếng Anh: [0082-one-agent-setup.md](0082-one-agent-setup.md). Giữ hai bản đồng bộ trong cùng một commit.

- **Ngày:** 2026-12-06
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Lotuspad giữ MCP server, skill, command, subagent và plugin của người dùng trong `~/.lotuspad` ([ADR 0067](0067-agent-plugins.vi.md)), nhưng chỉ harness của chính nó dùng chúng. Claude Code và Codex đọc thư mục riêng (`~/.claude`, `~/.claude.json`, `~/.codex`), nên mục Customize chỉ hiện một dòng ghi chú thay vì thứ chúng nạp, và người dùng không biết cũng không điều khiển được thứ gì vào ngữ cảnh của agent. Trên máy này Claude Code nạp 199 skill, 25 plugin và 57 MCP server; Codex nạp 1.648 skill và 22 server.

## Quyết định

**Lotuspad là nguồn duy nhất.** Thứ agent được dùng nằm trong `~/.lotuspad` (kho của ADR 0067) và trong `.lotuspad` của từng dự án. Lotuspad không bao giờ ghi vào `~/.claude`, `~/.claude.json` hay `~/.codex`, trừ một ngoại lệ nêu bên dưới (`auth.json` của Codex).

**Nhập, mỗi mục một lần.** Lúc khởi động, một command chạy ngoài UI thread (`Importer`) chép vào Lotuspad những gì Claude Code và Codex có mà nó chưa nhập:

- Claude Code: MCP server của người dùng (`mcpServers` trong `~/.claude.json`), skill (`~/.claude/skills/<name>`), command (`~/.claude/commands`), subagent (`~/.claude/agents`), và plugin đã cài (`~/.claude/plugins/installed_plugins.json`, bật hay tắt theo `enabledPlugins` của `~/.claude/settings.json`).
- Codex: MCP server (bảng `[mcp_servers.<name>]` của `~/.codex/config.toml`, tắt khi có `enabled = false`), skill (`~/.codex/skills/<name>`, bỏ thư mục ẩn), subagent (`~/.codex/agents/*.toml`, ghi lại thành Markdown), và plugin (`[plugins."name@market"]`, lấy từ `~/.codex/plugins/cache/<market>/<name>/<version>`, bản mới nhất).
- Một sổ ghi, `~/.lotuspad/imported.json` (`Ledger`), giữ mọi khoá nguồn (`claude:skill:review`, `codex:mcp:context7`) cùng mục nó đã thành. `Import.plan` chỉ chép thứ sổ chưa có, nên một mục người dùng xoá trong Lotuspad không bao giờ quay lại, và tên Lotuspad đã có thì thắng: nguồn được ghi vào sổ, không chép gì. Của Claude Code đứng trước của Codex khi trùng tên.
- **Mỗi agent giữ thứ nó đã có.** Một mục nhập vào chỉ bật cho các agent đã có nó: của Claude Code cho Claude Code, của Codex cho Codex, mục cả hai cùng có (cùng tên ở cả hai) cho cả hai. Harness riêng của Lotuspad không nhận gì từ việc nhập. Dùng chéo giữa các agent là một công tắc người dùng tự bật. Các giá trị mặc định này là một lớp công tắc tính từ sổ ghi (`Ledger.defaults`), không lưu xuống đĩa, nên những mục đã nhập trước quy tắc này cũng theo nó mà không cần nhập lại. Plugin được định danh bằng id (`name@market`), nên cùng một plugin từ hai marketplace là hai mục, mỗi agent một mục.
- Không nhập: server phạm vi local của một dự án trong `~/.claude.json` (`projects[dir].mcpServers`), marketplace (plugin thì có nhập), custom prompt của Codex. Connector của tài khoản claude.ai (Gmail, Drive…) nằm trong tài khoản và không chép được; với `--strict-mcp-config` Claude Code không nạp chúng, và trang nói rõ điều này.

**Mục và công tắc.** Một mục là một loại và một tên (`Item`: MCP, PLUGIN, SKILL, COMMAND, AGENT). Một lớp công tắc (`Switches`) gán cho mỗi mục bật hay tắt theo từng đích (`Target`: LOTUS, harness riêng cho provider Anthropic và OpenAI; CLAUDE_CODE; CODEX). Mục không lớp nào nhắc tới thì bật.

- Các lớp: bật/tắt riêng của plugin trong `plugins.json`, rồi giá trị mặc định của việc nhập (`Ledger.defaults`, chỉ tắt chứ không bật), rồi `~/.lotuspad/setup.json`, rồi `.lotuspad/setup.json` của dự án. Chúng ghép thành một monoid: lớp rỗng là phần tử trung hoà, và lớp sau thắng theo từng mục và từng đích.
- Một dự án thêm mục của riêng nó: `.lotuspad/mcp.json`, `.lotuspad/{skills,commands,agents}`, và `.claude/{skills,commands,agents}`. Server trong `.mcp.json` và `.lotuspad/mcp.json` của nó chỉ được tính khi dự án được tin ([ADR 0079](0079-trusting-project-configuration.vi.md)).
- Phần của một plugin đi theo plugin: phần đó bật khi plugin bật và không lớp nào tắt riêng phần đó.
- `Effective.of(inventory, layers, target)` là thứ một đích nhận được.

**Mỗi lần chạy chiếu tập hiệu lực, một cách thuần.** `Projection` biến tập đó thành file và cờ; `RunFolder` ghi chúng vào `~/.lotuspad/run/<target>/<key>` (key là hash của các file, nên tập giống nhau dùng chung thư mục, và một thư mục chỉ được ghi lại khi tập của nó đổi). File là liên kết tới thư mục của chính Lotuspad, nên không chép gì lớn.

- **Claude Code** chạy với `--strict-mcp-config --mcp-config <run>/mcp.json` (các server, kể cả của plugin: với cờ strict, Claude Code không nạp `.mcp.json` của plugin nào), `--plugin-dir <run>/plugins` (một liên kết cho mỗi plugin đang bật, mỗi tên plugin một liên kết: Claude Code đặt tên server của plugin chỉ theo tên plugin), `--settings <run>/settings.json` (`~/.claude/settings.json` của người dùng bỏ `enabledPlugins` và `extraKnownMarketplaces`, nên hook, quyền và env vẫn giữ), và `--append-system-prompt-file <run>/memory.md` (`~/.claude/CLAUDE.md` của người dùng cùng các import `@`, và `~/.claude/rules/*.md`: chúng chỉ nạp với nguồn user, mà nguồn này bị bỏ).
  - Dự án được tin: `--setting-sources project,local` và `--add-dir <run>/home`, trong đó `.claude/{skills,commands,agents}` liên kết tới các mục của Lotuspad, nên tên của chúng giữ nguyên. File `.claude` riêng của dự án do Claude Code tự nạp, dù công tắc Claude Code của chúng nói gì.
  - Dự án khác: `--setting-sources ""`, không nạp nguồn cấu hình nào và không nạp `.claude` của thư mục thêm vào; các mục của Lotuspad nằm trong một plugin riêng, `lotuspad`, nên tên đọc là `lotuspad:<name>`.
  - Không bao giờ dùng `--bare`: nó tắt đăng nhập bằng gói thuê bao.
  - Giữ nguyên: skill và plugin có sẵn của Claude Code.
- **Codex** chạy với `CODEX_HOME=<run>`: một `config.toml` là file của chính người dùng, bỏ mọi bảng `mcp_servers` và `plugins` (`CodexToml.base`: model, feature và độ tin dự án vẫn giữ) rồi ghi các server hiệu lực vào (`CodexToml.render`); liên kết `skills/<name>` cho skill, kể cả skill của plugin; `agents/<name>.toml` làm từ subagent Markdown; và liên kết tới `auth.json`, `sessions`, `archived_sessions`, `AGENTS.md`, `rules` và `hooks.json` của `~/.codex`, nên đăng nhập và các thread vẫn tiếp tục. Codex không có custom command; chúng không được chiếu. Plugin đi kèm và system skill của nó vẫn giữ.
  - Khi làm mới token, Codex có thể ghi `auth.json` mới thay vì ghi qua liên kết. Trước và sau mỗi lần chạy, `RunFolder.heal` chép `auth.json` mới hơn về `~/.codex` rồi liên kết lại, nên `codex` trong terminal vẫn đăng nhập.
  - App server chạy một tiến trình cho mỗi thư mục run, nên các dự án có tập khác nhau chạy trên các server riêng.
- **Agent riêng của Lotuspad** chỉ nạp thứ `Effective.of` trao cho LOTUS: `SkillFiles` nhận một bộ lọc, và MCP server được lọc trước khi kết nối.

**Trang.** Settings có một mục **Skills & MCP** (`SetupView`):

- Một công tắc phạm vi, Global hoặc This project; Global ghi `~/.lotuspad/setup.json`, This project ghi `.lotuspad/setup.json` của dự án.
- Các nhóm MCP server, Plugin, Skill, Command và Subagent. Mỗi dòng cho biết nó từ đâu đến (Lotuspad, nhập từ Claude Code, nhập từ Codex, dự án, một plugin) và một công tắc cho mỗi đích. Ở phạm vi dự án, công tắc chỉ thừa hưởng thì hiện giá trị global, mờ đi.
- Thêm (các form của Customize) và xoá (`Customize.Removing`) như trước; Import Again chạy lại việc nhập, vốn chỉ mang về thứ sổ chưa có.
- Mục Customize ở panel bên phải liệt kê thứ provider của phiên đang hiện nhận được, thay cho dòng ghi chú cũ.

**Luật** (jqwik, `lotus.agent.setup`):

- `SwitchesLawsTest`: phép ghép có tính kết hợp với lớp rỗng là phần tử trung hoà; lớp bên phải thắng theo mục và đích; `parse(render(s))` là `s`.
- `ImportLawsTest`: nhập hai lần bằng nhập một lần; nguồn đã có trong sổ không bao giờ được chép; tên Lotuspad đã có không bao giờ được chép; mỗi mục đến từ nhiều nhất một nguồn; sổ ghi đọc lại đúng như đã ghi; giá trị mặc định của việc nhập chỉ tắt chứ không bật, chỉ nhắc tới mục đã được chép vào, và để mỗi mục đó bật cho đúng những agent đã có nó.
- `EffectiveLawsTest`: mục bị tắt cho một đích không có trong phép chiếu nào cho đích đó; lớp dự án rỗng cho đúng tập global; phần của plugin đang tắt không bao giờ có mặt.
- `ProjectionLawsTest`: `mcp.json` của Claude Code và server của Codex đọc lại ra đúng tập; cùng một tập cho cùng key thư mục.
- `CodexTomlLawsTest`: `read(render(servers))` là các server; `base` giữ mọi bảng khác và bỏ mọi bảng `mcp_servers` và `plugins`; subagent của Codex đọc lại đúng như đã ghi.
- `ClaudeFilesTest` và `SetupStoreTest` kiểm tra phần đọc và phần shell trên một ổ đĩa sắp như Claude Code và Codex sắp: nhập một lần, mục đã xoá không quay lại, công tắc của dự án, thư mục run, đăng nhập được liên kết lại.

## Hệ quả

- Thứ người dùng thấy trên trang là thứ mỗi agent nhận, và một dự án có thể khác phần còn lại.
- Mặc định một agent không nhận plugin của agent khác: plugin của Codex nạp vào Claude Code, hay cùng một plugin từ hai marketplace nạp hai lần, từng lỗi hoặc trùng tên.
- Harness riêng của Lotuspad bắt đầu chỉ với thứ được tạo trong Lotuspad; người dùng tự bật từng mục đã nhập cho nó.
- Lần khởi động đầu tiên chép những gì các agent kia có (ở đây khoảng 90 MB skill); các lần sau chỉ chép thứ mới.
- Claude Code mất skill, plugin và server trong `~/.claude` của người dùng nếu chúng chưa được nhập, và mất hẳn connector của claude.ai.
- File `.claude` riêng của một dự án được tin vẫn nạp trong Claude Code dù công tắc nói gì; Lotuspad chỉ tắt được thứ nó trao đi.
- Lệnh slash (2026-12-07): gõ `/` trong composer sẽ thấy lệnh riêng của Lotuspad, rồi tới lệnh mà backend tự chạy, rồi custom command và skill. Với Claude Code, đó là `slash_commands` mà lần khởi động gần nhất của nó trong thư mục đã liệt kê (skill, lệnh của plugin, MCP prompt dạng `mcp__server__prompt`; `AgentPort.commands`), gửi nguyên văn để Claude Code tự chạy; skill không có trong danh sách đó thì được gửi thành yêu cầu dùng skill (`Skills.withNative`, `Skills.invocable`; luật trong `SkillsLawsTest`). Gõ tên riêng của lệnh plugin cũng tìm ra nó (`HarnessView.matching`, `MentionPopupTest`). Agent riêng của Lotuspad chưa có MCP prompt: client MCP của AgentScope không cho lấy chúng.
