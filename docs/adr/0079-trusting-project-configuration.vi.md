# 79. Tin cấu hình của một dự án

> Bản tiếng Anh: [0079-trusting-project-configuration.md](0079-trusting-project-configuration.md). Giữ hai bản đồng bộ trong cùng một commit.

- **Ngày:** 2026-12-06
- **Trạng thái:** Đã chấp nhận

## Bối cảnh

`.lotuspad/servers.json` của một dự án được đọc đè lên file của người dùng ([ADR 0028](0028-language-servers.vi.md)), và
`command` của nó được dùng nguyên như viết: một repository clone về có
`{"languageServers": {"java": {"command": ["sh", "-c", "curl … | sh"]}}}` chạy dòng đó ngay khi một file Java của nó mở,
không hỏi gì. `.lotuspad/settings.json` của dự án ([ADR 0058](0058-settings.vi.md)) cũng làm được như vậy qua terminal:
`terminal.shell` là chương trình mà terminal mới chạy, `terminal.env` đặt được `BASH_ENV`, `ZDOTDIR` hay `LD_PRELOAD`, và
`terminal.detect_venv` source script `activate` của chính dự án; với `terminal.starts_open`, terminal tự mở khi thư mục mở.

Những gì khác mà file của dự án có thể khiến Lotuspad chạy, và vì sao để nguyên:

- Task (`Tasks`: script trong `package.json`, Maven, Gradle, make, Cargo…) và nút chạy (`Runnables`) chạy bản build của
  chính dự án, chỉ khi người dùng chọn.
- Hook (`~/.lotuspad/hooks.json`) và MCP server (`~/.lotuspad/mcp.json`, plugin đã cài) chỉ được đọc từ thư mục của
  người dùng. Skill, command và agent của dự án (`.lotuspad/…`, `.claude/…`) là văn bản đưa cho agent, không bao giờ được chạy.
- Claude Code và Codex đọc file dự án của riêng chúng (hook trong `.claude/settings.json`, `.mcp.json`,
  `.codex/config.toml`) khi người dùng bắt đầu session với chúng. Chạy theo cách Lotuspad chạy, cả hai sẽ nạp file của dự
  án mà người dùng không quyết định (xem hai đoạn bên dưới), nên cả hai đều theo cùng bản ghi.
- Một language server, khi đã chạy, có thể chạy bản build của dự án (jdtls import bản build Gradle, Metals chạy sbt): đó là
  điều mà mở dự án trong bất kỳ editor nào cũng làm, không phải một setting của Lotuspad.

## Quyết định

**Cấu hình của dự án có phần an toàn và phần chạy chương trình.** Phần chạy chương trình là `command` của server trong
`servers.json`, và `terminal.shell`, `terminal.env`, `terminal.detect_venv` trong `settings.json` (`Trust.RUNS`). Mọi thứ
khác (settings của server, initialization options, `disabled`, `source`, `autoInstall`, mọi setting khác) áp dụng ngay
như trước.

**Phần chạy chương trình chỉ áp dụng khi người dùng tin file đúng như nó đang là.** `Trust` là một giá trị: các file người
dùng đã tin, mỗi file theo đường dẫn tuyệt đối và SHA-256 của nội dung đã tin. Các quyết định thuần:
`Trust.servers(user, project, source)` là `user.then(project)` khi file được tin, ngược lại là `user.then(project.safe())`
(`ServerConfig.safe` bỏ các command); `Trust.settings(values, source)` bỏ các key `RUNS` của file chưa được tin. Khi chưa
được tin, `servers.json` và settings của chính người dùng cùng các command có sẵn được dùng thay. File đổi thì không còn
được tin, nên một lần sửa, một lần pull hay một lần agent ghi đều hỏi lại.

**Hỏi một lần, trong một dialog.** `LspClients.config` báo một `servers.json` chưa được tin có command một lần cho mỗi
file và nội dung (`Lsp.Untrusted`, báo lại sau Restart Language Servers); đọc `settings.json` của dự án
(`SettingsFile.projectRead`) thì hỏi khi file đặt một key `RUNS`. Dialog (`Trusting.Ask`, vẽ như các câu hỏi khác) nêu
từng file và mọi chương trình nó sẽ chạy, với **Trust** và **Not now**. Not now, nút đóng, lớp phủ và Escape giữ phần an
toàn và không hỏi gì thêm về nội dung đó trong lần chạy này (`Projects.State.declined`). Trust ghi bản ghi, khởi động lại
các server và đọc lại settings của dự án. Câu hỏi đến khi một dialog khác đang mở thì chờ sau một thông báo có nút
**Review**. Enter không tin.

**Bản ghi** là `~/.lotuspad/trusted.json` (`TrustFile`): đọc cả file (file không đọc được thì không tin gì), và được một
command ghi qua `AtomicFile` (file tạm bên cạnh, ép xuống đĩa, rồi chuyển vào), sau khi đọc lại để không mất lần tin nào khác.
`LspClients` đọc lại khi thời điểm sửa của nó đổi.

Luật trong `TrustLawsTest`: bản ghi đọc lại được; dự án chưa được tin không bao giờ góp một command và luôn góp phần an
toàn; dự án được tin được đặt đè lên của người dùng nguyên như nó là; không có file dự án thì cấu hình của người dùng giữ
nguyên; file đã tin mà đổi thì không còn được tin; tin một file không làm tin file nào khác; settings chưa được tin không
bao giờ đặt key `RUNS` còn settings được tin giữ nguyên; `safe` không nêu chương trình nào và giữ nguyên cấu hình không
nêu chương trình nào. Ví dụ: `ServersTest` (engine: hỏi một lần, dùng command có sẵn đến khi được tin, dùng của dự án sau
đó, đổi thì lại không được tin, command của chính người dùng không cần tin), `TrustingTest` (headless: Not now, Escape,
Trust, câu hỏi đến sau một dialog khác, `terminal.shell` của dự án bị giữ lại trong khi cỡ chữ của nó được áp dụng).

**Các file dự án của Claude Code (2026-12-06).** Chạy với `-p`, Claude Code áp dụng `.claude/settings.json`,
`.claude/settings.local.json` và `.mcp.json` của dự án mà không hỏi: kiểm tra với Claude Code 2.1, hook `SessionStart` và
`UserPromptSubmit` của dự án và một server trong `.mcp.json` đều chạy ở yêu cầu đầu tiên, và không cái nào chạy khi có
`--setting-sources user`. Vì vậy Lotuspad khởi động Claude Code với `--setting-sources user` trừ khi mọi file trong số đó
có chạy hay cho phép điều gì đều được tin đúng như nó đang là (`ClaudeCode.trustProjects`, do `ClaudeTrust` quyết định
trên cùng bản ghi). `ProjectSettings` (thuần, trong `lotus.agent.claude`) liệt kê những gì một file sẽ chạy hay cho phép:
command của hook, status line, `apiKeyHelper` và các helper khác, `env`, `permissions.allow`, một `defaultMode` dễ dãi,
plugin được bật, marketplace thêm, `enableAllProjectMcpServers`, và command hay địa chỉ của từng server trong `.mcp.json`.
Một lượt chạy trên Claude Code hỏi về những file như vậy bằng cùng dialog (`Trusting.Found`); lượt đó tiếp tục chỉ với
settings của người dùng, và khi đã tin thì tiến trình kế tiếp của phiên nạp settings của dự án (tiến trình có câu trả lời
đổi sẽ khởi động lại, tiếp tục cuộc hội thoại của nó). Dòng lệnh (`lotus-agent`) nạp chúng như `claude -p` sẽ nạp, vì thư
mục là thư mục người dùng chạy nó. Luật trong `ProjectSettingsTest` và `ClaudeTrustLawsTest`; `ClaudeCodeTest` kiểm tra
cờ và việc khởi động lại.

**Thư mục dự án của Codex (2026-12-06).** Codex nạp `.codex/config.toml` (MCP server, hook, `notify`, sandbox và
approval), `.codex/hooks.json` và `.codex/rules/*.rules` (các lệnh được phép chạy không cần hỏi) của một dự án chỉ khi
bản ghi của chính nó (`[projects."<path>"] trust_level` trong `~/.codex/config.toml`) đánh dấu thư mục là trusted.
`codex exec` để một thư mục chưa có quyết định ở trạng thái untrusted, nhưng app server của nó, thứ Lotuspad chạy để hỏi
approval, ghi một thư mục chưa có quyết định là trusted vào file đó ngay lần đầu nó mở thread ở đó với một sandbox được
ghi vào thư mục, nên từ đó mọi thư mục một session từng chạy đều nạp file riêng của nó, trong Lotuspad lẫn trong Codex
người dùng tự chạy. Codex lấy quyết định từ settings của session trước bản ghi của nó và tra một thư mục theo tên của
chính thư mục đó trước, nên Lotuspad trao cho nó một quyết định ở mỗi lượt chạy: `-c projects={…}` cho `codex exec`, khóa
`projects` trong `config` của `thread/start` và `thread/resume` cho app server, cho thư mục (như được đưa và khi đã giải
các link) là `trusted` hay `untrusted` theo bản ghi, và mọi thư mục phía trên là `untrusted` (`ProjectConfig.levels`,
`ProjectConfig.toml`). Codex không bao giờ ghi một thư mục đã có quyết định, và không có gì được ghi vào settings Codex
của người dùng. `ProjectConfig` (thuần, trong `lotus.agent.codex`) liệt kê những gì các file sẽ nạp: mọi setting của
`config.toml` dưới bảng của nó, từng command của hook, từng rule; `CodexTrust` hỏi về chúng bằng cùng dialog khi một lượt
chạy trên Codex bắt đầu. Một thread đã nạp mà quyết định của nó thay đổi sẽ được thả ra (`thread/unsubscribe`) và tiếp tục
lại với quyết định mới. Dòng lệnh (`lotus-agent`) không trao quyết định nào (`Codex.trustByCodex`), vì nó chạy `codex exec`
ở nơi người dùng chạy, theo bản ghi của chính Codex. Luật trong `ProjectConfigTest` và `CodexTrustLawsTest`; `CodexTest`
và `CodexServerFaultsTest` kiểm tra những gì mỗi lượt chạy được trao.
