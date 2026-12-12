# 113. Skills &amp; MCP của Lotus Studio: store là value, một performer, dialog nằm trong trang

> Bản tiếng Anh: [0113-studio-skills-and-mcp.md](0113-studio-skills-and-mcp.md). Giữ cả hai khớp nhau trong cùng một commit.

- **Ngày:** 2026-12-10
- **Trạng thái:** Đề xuất (bước 17 trong roadmap của ADR 0110, nửa đầu)
- **Bối cảnh:** Setup › Skills &amp; MCP của Lotuspad (ADR [0082](0082-one-agent-setup.vi.md),
  dialog của nó [0095](0095-mcp-connect.vi.md), phần đăng nhập Claude Code
  [0104](0104-claude-code-live-switches-and-mcp-sign-in.vi.md)) cho thấy mọi agent được dùng gì và
  bật tắt theo từng target. Lotus Studio đã có các tầng ([0110](0110-lotus-studio-layers.vi.md)) và
  agent ([0111](0111-studio-agent-bridge.vi.md)); trang này là mảnh thứ tư, và bản của Lotuspad gọi
  `Pad.update`, ghi đĩa ngay giữa update và giữ dialog trong `Harness`.

## Quyết định

**Model của thiết lập là của `lotus.agent.setup`, không chép lại.** `Snapshot`, `Switches`,
`Effective`, `Item`, `Target`, `Origin`, `McpScope` được đọc nguyên như chúng có; store, file của
các switch và file của các MCP server vẫn ở chỗ ADR 0082 và ADR 0095 đặt. Lotus Studio giữ thư mục
của riêng nó (`lotus.studio.home`, mặc định `~/.lotus-studio`), nên store của nó là
`~/.lotus-studio`: hai ứng dụng không dùng chung một thiết lập khi cả hai cùng được cài.

**File riêng của thư mục đang mở được đọc như của chính người dùng.**
`SetupStore.read(root, trusted)` nhận `true`, như `.lotuspad/settings.json` của một dự án vốn đã
vậy: trang liệt kê server của dự án, còn ai được *chạy* một server là việc của agent lúc chạy, không
phải của trang. Mở trang không nhập gì và không chạy gì.

**`domain.setup` là state và luật của trang.**

- `Setup` giữ scope (mọi dự án hay dự án này), filter, snapshot, dialog, server mà trang hỏi trước
  khi xoá, đang đọc hay không, và điều lần ghi cuối không làm được. `rows()` cho các dòng trang vẽ:
  mỗi item một lần, không có item nào của dự án khi ở scope chung, chỉ tên khớp filter — luật mà một
  màn hình vài nghìn skill cần.
- `McpDraft` là `McpDraft` của Lotuspad, làm thuần cho tầng: địa chỉ được đọc như chuỗi (`host`,
  `path`) thay cho `java.net.URI`, thứ `ArchitectureTest` cấm trong domain. Luật của nó là của
  `McpDraftLawsTest`: một server được dán đọc lại ra chính nó, lưu một bí mật thì file không giữ giá
  trị nào của nó, file của dự án từ chối giá trị như vậy, một tham chiếu không bao giờ là bí mật.
- `SetupMessage` mang cả message của dialog: dialog là state của chính trang này, nên một họ sealed
  thứ hai chỉ tách đôi một cỗ máy.

**`application.setup` hỏi một họ, `SetupRequest`.** `Read`, `WriteSwitch`, `SaveServer`,
`RemoveServer`, `ProbeServer` và `SecretsPlace`; một handler hỏi cả họ thay vì sáu request lẻ giữ
`asks()` trung thực, và dispatcher vẫn từ chối một họ không có performer. Một performer,
`infrastructure.setup.SetupPerformer`, làm tất cả trên một `StudioSetup`, với `SetupStore` được tạo
ở lần dùng đầu (chọn store bí mật của hệ thống là đọc nền tảng) và các file như của Lotuspad
(`ServerFiles`: file của một server, bí mật của riêng nó, và chỉ thế).

**Một switch được ghi rồi đọc lại store.** Snapshot là sự thật duy nhất mà các dòng được vẽ từ đó;
một lần ghi trả lời bằng store như hiện có (`Written`), đọc ngay trong cùng performer để trang không
bao giờ hiện một switch chưa được ghi. Scope chung ẩn các dòng của dự án, và một switch của dự án chỉ
kế thừa thì vẽ mờ.

**Section được đọc bằng một message, không bằng một lời gọi.** `SettingsHandler` gửi
`SetupMessage.Show()` khi section được chọn (ADR 0110: một tính năng gửi message, không bao giờ gọi
handler của tính năng khác), và trang tự hỏi `SetupRequest.Read`.

**Dialog là một cỗ máy.** Editing, Testing, Connected, Failed: một lần sửa mở attempt mới, nên câu
trả lời của một lần thử cũ không đổi gì (`SetupMessage.Probed` mang attempt). Save kiểm tra các ô rồi
kết nối như agent sẽ kết nối (`McpProbe`, tối đa 20 giây, ngoài UI thread); server trả lời thì được
ghi, server không trả lời thì dialog ở lại với lỗi và những dòng cuối nó in ra, và Save anyway vẫn
ghi. Sửa một server giữ nguyên file và tên của nó; thêm một server thì từ chối tên mà file đích đã
có. Xoá thì hỏi trước, rồi lấy server ra khỏi file và xoá những bí mật là của riêng nó mà không
server nào còn dùng.

**Một lần nhập được hiện trước khi áp dụng.** "Import again" hỏi `Importer.preview()` — thêm vào
`lotus.agent.setup` để plan (những gì sẽ được chép, và ledger nó để lại) là của chính importer, không
phải bản sao thứ hai của luật đó — và trang hiện các item theo loại; Import áp dụng nó
(`Importer.run`) rồi đọc lại store. Xem trước không ghi gì. Giữa lúc xem trước và lúc áp dụng, nguồn
có thể đã đổi, nên thứ được chép là thứ mới ở đúng lúc áp dụng: bản xem trước không bao giờ hứa ít
hơn nó liệt kê, và có thể liệt kê ít hơn một item so với lúc chép.

**Đăng nhập MCP của Claude Code vẫn là của Claude Code.** "Check sign-ins" hỏi một Claude Code sống
ngắn (`ClaudeCode.checkMcp`) xem các server của nó đứng thế nào trong thư mục đang mở; server mà nó
nói đang chờ đăng nhập thì có một nút, chạy `ClaudeCode.signIn` (trang `mcp_authenticate` mở trong
trình duyệt, token do Claude Code giữ, tối đa năm phút) với reach mà nguồn gốc của nó cho: server của
riêng dự án thì chỉ thư mục đó, mọi server khác thì mọi thư mục. Cancel dừng process phụ. Đây là hành
vi của ADR 0104 mà không cần session của Lotuspad: agent của Studio là AgentScope, nên không có gì của
Studio để nối lại — lần đăng nhập là của Claude Code, và lần chạy sau của nó trong terminal có nó.
Lần đăng nhập thất bại, hay kết thúc mà server vẫn chờ, sẽ báo kèm nút Sign in in a terminal: nó chạy
`claude mcp login <server>` của chính Claude Code trong một tab terminal ở thư mục đó, đóng Settings để
tab hiện ra. Lệnh này chỉ đọc cài đặt của riêng Claude Code, nên dòng lệnh chỉ được tạo
(`TerminalLogin.line`) cho server mà các cài đặt đó có — `~/.claude.json`, `.mcp.json` của dự án, hay
một plugin Claude Code đang bật (`ClaudeFiles.lists`) — và chỉ cho tên mà shell không xử lý gì khi đã
đặt trong ngoặc; nếu không, thông báo nói lý do. Mỗi từ được đặt ngoặc theo luật của nền tảng, và trên
Windows cả dòng được đặt thêm một cặp ngoặc cho `cmd /c`.

**Cách gọi tên là của Studio.** Target `LOTUS` hiện "Studio" (đó là agent của chính ứng dụng này),
một item làm ở đây hiện "Studio" chứ không phải Lotuspad, và dòng của một scope ghi file của Studio
chứ không phải `~/.lotuspad/mcp.json`.

## Hệ quả

- Luật trong `SetupLawsTest`, `McpDraftLawsTest`, `TerminalLoginLawsTest` (có dòng lệnh đúng khi tên
  sạch và có trong cài đặt; các từ đọc lại đúng là lệnh) và `SetupHandlerTest`; store và các file đầu-cuối
  trong `StudioSetupTest`; ảnh `studio-setup`, `studio-setup-project`, `studio-setup-add`,
  `studio-setup-remote`, `studio-setup-remove`, `studio-setup-import` và `studio-setup-signin` trong
  `StudioShotsTest`, đã xem.
- Trang đã đủ, trừ những gì nó chưa làm: một lần đăng nhập không được lặp cho các thư mục mà server
  dùng chung chạm tới.
- Một server sửa thành tên khác sẽ thay server đang có tên đó trong file: tên bị cố định khi sửa,
  nên `put` không bao giờ để hai server ở chỗ của một.
- Bí mật mà một lần sửa không dùng nữa vẫn ở lại store: xoá an toàn cần đọc lại file của các server
  khác, việc mà một lần xoá làm còn một lần sửa thì không.
