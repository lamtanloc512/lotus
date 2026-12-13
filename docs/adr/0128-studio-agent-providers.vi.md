# 0128. Các provider của agent trong Lotus Studio, key và thiết lập Agent

> Bản đọc tiếng Việt của [0128-studio-agent-providers.md](0128-studio-agent-providers.md). Giữ hai bản khớp nhau trong cùng một commit.

- **Ngày:** 2026-12-11
- **Trạng thái:** Đề xuất (bước 17 trong roadmap của ADR 0110)
- **Bối cảnh:** Mục AI của Lotus Studio liệt kê năm provider, nhưng chỉ Anthropic và các dịch vụ
  tương thích OpenAI chạy được: Claude Code, Codex và OpenCode có trong danh sách mà không làm gì.
  Muốn đưa key thì phải sửa tay `agent.properties` hoặc đặt biến môi trường, trang không cho biết
  provider có chạy được không, và mục Agent thì trống, nên engine luôn chạy với tuỳ chọn mặc định.
  Lotuspad làm hết những việc này trong một lớp (`ScopeAgents`); Studio cần làm giống vậy theo các
  tầng của nó (ADR 0110).

## Quyết định

**Một port định tuyến mọi provider.** `infrastructure.agent.Backends` là `AgentPort` mà container
tạo ra. Mỗi lần chạy, nó đọc provider từ thiết lập: Anthropic và OpenAI đi qua AgentScope
(`SettingsAgent`, một `Agents` cho mỗi thư mục, model, key và tuỳ chọn); Claude Code, Codex (ưu tiên
app server để nó dừng lại hỏi, và dùng `codex exec` khi app server không khởi động được) và OpenCode
đi qua các runner của `lotus-agent`. Mỗi chương trình được tìm trên search path ở lần dùng đầu, và
được tìm lại chừng nào còn thiếu, nên chương trình cài trong lúc cửa sổ đang mở vẫn được thấy. Các
lời gọi sau của một session (trả lời, steer, dừng) đi tới provider mà lượt của nó đã chạy, bất kể
lúc đó thiết lập ghi gì, vì yêu cầu duyệt phải được trả lời bởi chính agent đã hỏi. Chương trình nào
không biết session thì được kể lại cuộc hội thoại tới giờ (`Replay`).

**Key do port giữ, không bao giờ nằm trong state.** `KeyFile` giữ mỗi dịch vụ một dòng
`<provider>.api_key` trong `~/.lotus-studio/agent.properties`, ghi nguyên file và chỉ người dùng đọc
được; key trong biến môi trường (`ANTHROPIC_API_KEY`, `OPENAI_API_KEY`) được ưu tiên hơn. Trang chỉ
giữ key trong lúc đang gõ trong hộp thoại nhập key: Continue gửi nó trong `SaveApiKey` rồi đóng hộp
thoại, quên luôn nó, và thứ trả về là một
`Access` có key đã che (chỉ còn bốn ký tự đầu và bốn ký tự cuối). Mọi giá trị mang key
(`AiMessage.TypeKey`, `SaveApiKey`, `SettingsPage.AiPage`, khoá cache của engine) đều che key trong
`toString`. Key đổi trong lúc cửa sổ đang mở có hiệu lực ngay ở yêu cầu kế tiếp, vì cache của engine
lấy key làm khoá. Dịch vụ tương thích OpenAI chạy trên máy này (`localhost`, `127.0.0.1`, `[::1]`)
chạy được mà không cần key.

**Mục AI cho biết provider đang chọn ở tình trạng nào.** Khi mục này hiện ra, hoặc chọn provider
khác trong lúc nó đang hiện, `AiFollowsPage` gửi `AiMessage.Check`; câu trả lời (`Access`: đã cài
chưa, tài khoản theo lời của provider, key đã che) được vẽ dưới các thiết lập của mục. Dịch vụ thì
hiện key đã che với Forget và Connect (hay Change key), nút này mở một hộp thoại (`AiMessage.Connect`,
`SettingsPage.AiPage.connecting`, `ui.settings.KeyDialog`): tên provider, nơi giữ key, một ô nhập và
Continue; Escape, nút đóng hay bấm ra ngoài thì đóng nó mà không giữ gì; công cụ dòng lệnh thì hiện đã cài chưa, với nút Install chạy
lệnh cài trong một tab terminal, và tài khoản của nó, với nút Sign in chạy `claude auth login` hay
`codex login` ở đó. OpenCode đăng nhập như Lotuspad làm: qua server riêng của nó, bằng tài khoản
OpenCode Console (`StartOpenCodeSignIn`, `FinishOpenCodeSignIn`, `AgentPort.openCodeSignIn`); trang
đăng nhập mở trong trình duyệt, một thông báo mở lại được trang đó, việc chờ kết thúc trong mười
phút, và kết quả vẫn được báo dù trang Settings đã đóng; key của tài khoản nằm lại ở OpenCode. Dòng
Providers của nó chạy `opencode auth login` trong terminal để đưa cho nó key riêng của một provider.
Mỗi câu trả lời lại hỏi readiness, nên composer theo kịp khi vừa lưu key hay vừa cài chương trình.

**Mục Agent đặt cách agent làm việc.** `AgentSectionSettings` liệt kê các thiết lập agent của
Lotuspad (chế độ mà session mới bắt đầu, số bước, đọc chỉ dẫn, nhắc plan, các lệnh được chạy không
cần hỏi, lúc nào tóm tắt cuộc hội thoại, sandbox, mạng của nó và các thư mục được ghi), và hàm thuần
`Working.of(settings)` đọc chúng thành chế độ và `AgentOptions`; generative UI vẫn tắt, vì cửa sổ
không vẽ nó. Session mới bắt đầu ở chế độ đã chọn.

**Mỗi lần chạy được giao kho setup.** Claude Code nhận các cờ của kho cho thư mục của nó
(`SetupStore.claudeSetup`); Codex chạy với `CODEX_HOME` mà kho ghi cho thư mục, mỗi home như vậy một
runner và một app server, phần đăng nhập của nó được nối lại sau mỗi lần chạy; agent chạy bằng
AgentScope kết nối tới các MCP server mà công tắc để bật cho Studio (`Target.LOTUS`). Server nào
không khởi động được (thiếu secret, trùng biến) thì được báo một lần cho mỗi thư mục và provider.

**File agent riêng của project chỉ chạy khi đã được tin tưởng.** Các file khiến Claude Code hay Codex
chạy một thứ gì đó (`.claude/settings.json`, `.claude/settings.local.json`, `.mcp.json`,
`.lotuspad/hooks.json` và `.lotuspad/mcp.json` của Lotuspad, và thư mục `.codex`) được hỏi qua chính
bản ghi dùng để tin tưởng `servers.json` của project (`trusted.json`, hàm thuần `ProjectFiles` trên
`domain.lsp.Trust`): theo từng nội dung, nên file đổi từ lúc được tin tưởng sẽ bị hỏi lại. Trước đó,
mỗi lần chạy chỉ nạp thiết lập riêng của người dùng. Lần chạy trong thư mục như vậy gửi
`TrustMessage.Ask`, mở câu hỏi, hoặc chờ sau một thông báo khi đang có hộp thoại khác; tin tưởng chỉ
các file agent thì không khởi động lại language server.

**Model của provider được đưa ra để chọn.** `Access` mang theo các model mà provider liệt kê (danh
sách riêng của Claude Code, Codex và OpenCode, của dịch vụ thì qua `Catalog` bằng key của nó), và mục
AI đưa chúng ra dưới dạng một ô chọn (model đang dùng và một mũi tên; bấm thì mở
`ContextMenu.ModelChoice`, một menu đủ mọi model, cuộn được khi dài, model đang dùng được đánh dấu);
chọn thì ghi model đó vào thiết lập Model, với công cụ dòng lệnh thì có thêm model mặc định của nó
(Model để trống). Khi provider chưa liệt kê model nào
(dịch vụ chưa có key, công cụ dòng lệnh chưa được hỏi), mục này đưa ra `Access.suggested` thay vào,
ghi rõ là gợi ý: các model mới nhất của Anthropic và OpenAI, các alias của Claude Code, còn Codex và
OpenCode thì không có, vì tên model của chúng tùy theo tài khoản.

**Agent chạy bằng AgentScope chạy hook của người dùng.** Mỗi agent tạo cho một thư mục được giao các
lệnh chạy sau khi sửa file (`afterEdit`) trong `~/.lotus-studio/hooks.json` của Studio, và các
lifecycle hook mà setup để bật cho Studio (`Effective.Payload.Hook` của `Target.LOTUS`): phần `hooks`
của file đó, những gì phần import mang sang từ Claude Code, và hook riêng của project
(`.claude/settings.json`, `.claude/settings.local.json`, `.lotuspad/hooks.json`) chỉ khi file của nó
đã được tin tưởng. Chúng chạy trước và sau mỗi lần gọi tool, ở mỗi yêu cầu, lúc session bắt đầu và
khi agent sắp dừng, như ADR 0102 quy định; hook nào trả lời "ask" thì lần gọi đó được hỏi người dùng
kể cả ở chế độ Auto; `transcript_path` của chúng là file của session trong kho của Studio
(`SessionStore.transcript`). Phần không đọc được thì được báo một lần cùng các vấn đề khác của thư
mục.

**Palette cũng tới được provider.** Run Command in Background hỏi `AgentPort.background` cho
session (chỉ agent của AgentScope), Change Effort đặt `ai.effort` thành mức kế tiếp mà provider
nhận (`Efforts`), và Always Allow trả lời các lời gọi rồi thêm một quy tắc cho mỗi lời gọi vào
`agent.allowed_commands` (`Allowing`, `Permissions.ruleFor`; quy tắc có dấu phẩy hay xuống dòng bị
bỏ qua, vì danh sách không giữ được nó). Câu trả lời và lệnh chuyển sang chạy nền đi tới agent mà
lượt của session đã chạy, nên thiết lập có đổi giữa chừng cũng không khiến agent khác trả lời.

**Compact Conversation tóm tắt một session ở nền.** Lệnh này hỏi model một lần, trong một session
riêng bị quên ngay sau đó (`AgentPort.summarize`, chạy trên provider mà thiết lập đang chọn, mọi
công cụ bị từ chối), để tóm tắt hội thoại của session đang xem tới chỗ nó đang đứng, bỏ qua các
steer model chưa đọc (`domain.agent.Compaction`, giữ theo từng session trong `Waiting`; `SumUp`).
Session vẫn chạy tiếp trong lúc đó. Bản tóm tắt được đưa vào khi session rảnh, ngay lập tức hoặc khi
lượt của nó kết thúc: nó được thêm sau các mục nó tóm tắt (các mục này vẫn còn cho người dùng
đọc), transcript được ghi, và engine quên cuộc hội thoại (`ForgetMemory`), nên request kế tiếp mang
theo bản tóm tắt và những gì sau nó (`Replay`). Không hỏi gì khi chưa có request nào từ bản tóm tắt
trước, hay khi một bản đang được làm; bản tóm tắt mà hội thoại đã đổi trong lúc chờ (một lần
rewind) bị bỏ, và lỗi thì được báo.

**Show What a Request Carries hỏi backend mà session đang chạy.** Lệnh này mở một hộp thoại phủ cửa
sổ và hỏi, ngoài luồng UI, backend đó nạp những gì trước mỗi request (`ReadContext`,
`AgentPort.context`): agent riêng của Studio liệt kê prompt, các file hướng dẫn, memory, skill,
subagent, công cụ và MCP server cùng cách chúng được cache; Claude Code đếm chúng trong tiến trình
đang chạy, nếu không thì trong một tiến trình chạy ngắn; Codex đọc chúng từ đĩa; OpenCode không cho
biết gì. Hộp thoại thêm hội thoại của chính session khi backend không đếm, và chỉ phần đi kèm riêng
request kế tiếp khi backend đã đếm, rồi chốt tổng theo số backend đếm, nếu không thì theo lần đếm
gần nhất của model cho session (`domain.agent.Carried`, nằm trong `Inspect`). Câu trả lời về sau khi
hộp thoại đã đóng, hay cho session khác, thì bị bỏ qua.

**Inline Assist viết lại các dòng ngay tại chỗ.** ⌃↩, lệnh Inline Assist trong palette hay nút
lấp lánh trên toolbar của editor mở một thanh phía trên editor, trên các dòng mà vùng chọn chạm tới
(dòng của con trỏ khi không chọn gì; vùng chọn dừng ở đầu một dòng thì không lấy dòng đó). Câu người
dùng gõ được gửi cho model một lần, không có công cụ, qua cùng `AgentPort.summarize` như bản tóm tắt
(`AskRewrite`), kèm tối đa 3000 ký tự trước các dòng và 1500 ký tự sau; câu trả lời, đã bỏ code
fence và các dòng trống quanh nó, kết thúc giống các dòng cũ, được hiện thành diff so với chúng để
nhận (⌘↩), bỏ (Escape), hay hỏi lại bằng câu khác (Enter). Nhận thì nó được đưa vào thành một lần
sửa, Undo lấy lại được, và chỉ khi các dòng còn như lúc hỏi model; file chỉ đọc hay chưa có tên thì
bị từ chối (`domain.inline.InlineAssist`, `application.inline.InlineHandler`,
`ui.inline.InlineView`).

**Agent được làm gì là việc của riêng người dùng.** Các thiết lập AI và Agent không phải
`perProject`: file `.lotuspad/settings.json` của một project không đặt được provider, địa chỉ dịch
vụ, các lệnh chạy không cần hỏi hay sandbox, vì mở một thư mục không được phép gửi code hay key của
nó đi nơi khác, hay nới rộng những gì agent được chạy.

## Hệ quả

- Luật: `WorkingLawsTest` (mặc định trùng với của engine trừ generative UI; chế độ đọc lại đúng; số
  bước ít nhất là một; phần tử của danh sách không bao giờ rỗng), `AccessLawsTest` (key đã che không
  bao giờ dài hơn key, không bao giờ là chính key khi key dài hơn tám ký tự; chỉ công cụ dòng lệnh mới
  có đăng nhập và cài đặt; model được đưa ra thì ít, có trong danh sách và giữ model đang dùng; dịch
  vụ dùng key luôn có gợi ý, không trùng nhau), `EffortsLawsTest` (mức effort kế tiếp luôn là mức
  provider nhận; đi hết một vòng thì quay lại), `CompactionLawsTest` (bản tóm tắt phủ đúng các mục
  lúc được hỏi, chỉ được hỏi khi có request từ bản trước, được đưa vào bằng cách thêm một mục và không
  dời gì, chờ khi session đang làm, và bị bỏ khi hội thoại đã đổi), `SummarizeTest`,
  `InlineAssistLawsTest` (các dòng chứa trọn vùng chọn và là dòng nguyên; câu trả lời được làm sạch
  và kết thúc như các dòng cũ; thao tác còn khớp văn bản cho tới khi các dòng đổi; prompt có câu hỏi
  và các dòng), `CarriedLawsTest` (mọi phần backend đưa đều được giữ; hội thoại được thêm một lần, thêm trọn chỉ khi
  backend không giữ phần nào; tổng là số backend đếm khi nó đã đếm, không bao giờ nhỏ hơn tổng các
  phần), `AllowingLawsTest` (danh sách giữ các mục cũ và có
  thêm mỗi quy tắc một lần; thêm lại không đổi gì), `KeyFileTest`, `BackendsHooksTest` (lệnh và
  lifecycle hook của file hooks; hook của project chỉ chạy khi đã được tin tưởng; file không đọc được
  thì được báo), `AiHandlerTest` (OpenCode đăng nhập qua server của nó, trang được mở và chờ dù
  trang Settings đóng, kết quả được báo và OpenCode được hỏi lại), `SettingsAgentTest`, `ProjectFilesLawsTest` (thư mục mà file không
  chạy gì thì không hỏi gì; tin tưởng những gì được hỏi thì không còn gì để hỏi; file đổi thì bị hỏi
  lại), `ProjectTrustTest`.
