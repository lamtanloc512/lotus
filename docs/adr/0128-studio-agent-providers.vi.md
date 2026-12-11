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
giữ key trong lúc đang gõ: Save gửi nó trong `SaveApiKey` rồi xoá ô nhập, và thứ trả về là một
`Access` có key đã che (chỉ còn bốn ký tự đầu và bốn ký tự cuối). Mọi giá trị mang key
(`AiMessage.TypeKey`, `SaveApiKey`, `SettingsPage.AiPage`, khoá cache của engine) đều che key trong
`toString`. Key đổi trong lúc cửa sổ đang mở có hiệu lực ngay ở yêu cầu kế tiếp, vì cache của engine
lấy key làm khoá. Dịch vụ tương thích OpenAI chạy trên máy này (`localhost`, `127.0.0.1`, `[::1]`)
chạy được mà không cần key.

**Mục AI cho biết provider đang chọn ở tình trạng nào.** Khi mục này hiện ra, hoặc chọn provider
khác trong lúc nó đang hiện, `AiFollowsPage` gửi `AiMessage.Check`; câu trả lời (`Access`: đã cài
chưa, tài khoản theo lời của provider, key đã che) được vẽ dưới các thiết lập của mục. Dịch vụ thì
hiện key, một ô nhập, Save và Forget; công cụ dòng lệnh thì hiện đã cài chưa, với nút Install chạy
lệnh cài trong một tab terminal, và tài khoản của nó, với nút Sign in chạy `claude auth login`,
`codex login` hay `opencode auth login` ở đó. Mỗi câu trả lời lại hỏi readiness, nên composer theo
kịp khi vừa lưu key hay vừa cài chương trình.

**Mục Agent đặt cách agent làm việc.** `AgentSectionSettings` liệt kê các thiết lập agent của
Lotuspad (chế độ mà session mới bắt đầu, số bước, đọc chỉ dẫn, nhắc plan, các lệnh được chạy không
cần hỏi, lúc nào tóm tắt cuộc hội thoại, sandbox, mạng của nó và các thư mục được ghi), và hàm thuần
`Working.of(settings)` đọc chúng thành chế độ và `AgentOptions`; generative UI vẫn tắt, vì cửa sổ
không vẽ nó. Session mới bắt đầu ở chế độ đã chọn.

**Agent được làm gì là việc của riêng người dùng.** Các thiết lập AI và Agent không phải
`perProject`: file `.lotuspad/settings.json` của một project không đặt được provider, địa chỉ dịch
vụ, các lệnh chạy không cần hỏi hay sandbox, vì mở một thư mục không được phép gửi code hay key của
nó đi nơi khác, hay nới rộng những gì agent được chạy.

## Hệ quả

- Luật: `WorkingLawsTest` (mặc định trùng với của engine trừ generative UI; chế độ đọc lại đúng; số
  bước ít nhất là một; phần tử của danh sách không bao giờ rỗng), `AccessLawsTest` (key đã che không
  bao giờ dài hơn key, không bao giờ là chính key khi key dài hơn tám ký tự; chỉ công cụ dòng lệnh mới
  có đăng nhập và cài đặt), `KeyFileTest`, `AiHandlerTest`, `SettingsAgentTest`.
- Việc tin tưởng file riêng của Claude Code và Codex trong project, kho setup giao cho mỗi lần chạy
  và danh sách model của các provider chưa có ở đây; `ScopeAgents` của Lotuspad đã có và sẽ làm tiếp.
