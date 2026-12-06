# 83. Đăng nhập OpenCode mà không giữ token của nó

> Bản tiếng Anh: [0083-opencode-sign-in.md](0083-opencode-sign-in.md). Giữ hai bản đồng bộ trong cùng một commit.

- **Ngày:** 2026-12-06
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** OpenCode Zen và OpenCode Go là các dịch vụ tương thích OpenAI trong Settings, cần dán key (`OPENCODE_API_KEY`, `Services`, `Catalog`). Người dùng muốn đăng nhập bằng trình duyệt thay vào đó. Một spike đã chạy server riêng của OpenCode 2.3.2 trên bản cài của máy này.

## Spike tìm thấy gì

- `opencode serve --hostname 127.0.0.1 --port N` in `server password <ngẫu nhiên>` ra standard output và đòi HTTP Basic cho mọi lời gọi, user `opencode`; gọi thiếu thì nhận `401`.
- `GET /api/integration` liệt kê 340 integration, mỗi cái có `methods[]` (`key`, `env`, `oauth`, `command`, `external`) và `connections[]` (các credential OpenCode đang giữ, theo id và nhãn, không bao giờ kèm bí mật).
- Đăng nhập bằng trình duyệt hoặc thiết bị có cho `opencode` (tên "OpenCode Console": tài khoản Zen, method `device`), `openai` (ChatGPT), `github-copilot`, `gitlab`, `xai` và vài cái khác. **`opencode-go` chỉ có `key` và `env`**: ở bản này không đăng nhập OpenCode Go bằng trình duyệt được.
- `POST /api/integration/opencode/connect/oauth {"methodID": "device"}` trả `{attemptID, url: "https://opencode.ai/console/device?user_code=…", instructions: "Enter code: …", mode: "auto", time: {created, expires}}` (mười phút). `mode: "auto"` nghĩa là server của OpenCode tự hoàn tất luồng device: client chỉ mở địa chỉ và hỏi trạng thái. `GET …/{attemptID}` trả `pending`; `DELETE …/{attemptID}` huỷ nó (`204`, sau đó không còn). Không lần đăng nhập nào được hoàn tất.
- Credential nằm trong kho của OpenCode. Server không có endpoint tương thích OpenAI nào dùng chúng: `/api/experimental/generate/text` nhận một prompt và một model rồi trả văn bản, không có message hay tool, nên harness riêng của Lotuspad không chạy trên nó được. Agent chỉ dùng được chúng qua session của OpenCode (`/api/session`, `/api/event`, `/api/permission/request`).

## Quyết định

1. Lotuspad không bao giờ đọc kho credential của OpenCode (`~/.local/share/opencode/opencode.db`, `auth.json`) và không bao giờ xin server token. Dùng tài khoản đó từ harness riêng của Lotuspad đòi đúng việc ấy, nên không làm.
2. Đăng nhập đi qua `opencode serve` trên loopback, khởi động với mật khẩu nó in ra, như `codex app-server`: bắt đầu, mở `url` trong trình duyệt, hiện `instructions`, hỏi trạng thái mỗi hai giây cho tới `complete`, `failed` hoặc `expired`, `DELETE` khi huỷ.
3. Tài khoản sau đó được dùng bằng cách chạy agent **trên OpenCode**: một backend thứ tư (provider `OPENCODE`) điều khiển session của `opencode serve` như `CodexServer` điều khiển thread của Codex, với sự kiện của nó thành `AgentEvent` và yêu cầu quyền của nó thành thẻ duyệt. Hiện nó đọc thiết lập của riêng nó: trao cho nó bộ của ADR 0082 (một cấu hình riêng, như Codex nhận `CODEX_HOME`) là việc làm sau, và mục Customize nói rõ điều đó.
4. Settings vẫn giữ key dán tay cho OpenCode Zen và Go, chạy trên agent riêng của Lotuspad; tài khoản được đăng nhập từ provider OpenCode, chạy trên OpenCode. OpenCode Go không có đăng nhập bằng trình duyệt, nên dù sao nó cũng giữ key.

## Đã làm

- `lotus.agent.opencode`: `OpenCodeEvents` (thuần: một dòng của luồng sự kiện đọc thành sự kiện của Lotuspad cho một session, điểm kết thúc của lượt chạy, một yêu cầu cấp quyền; các yêu cầu đang chờ; danh sách model), `SignIn` (thuần: một lần thử đăng nhập, trạng thái của nó, nhãn các tài khoản), và `OpenCode`, phần engine: `opencode serve --hostname 127.0.0.1 --port 0`, địa chỉ và mật khẩu đọc từ những dòng đầu nó in ra và chỉ giữ trong bộ nhớ, HTTP Basic cho mọi lời gọi, dừng khi đóng.
- Một lượt chạy tạo (hoặc dùng lại) một session OpenCode trong thư mục với chế độ thành luật cấp quyền (Auto cho phép hết; Accept Edits đọc và sửa; Ask chỉ đọc; Plan đọc và từ chối phần còn lại; luật sau thắng), gửi yêu cầu, rồi đọc `GET /api/event` tới khi lượt kết thúc hoặc hỏi; `answer` trả lời rồi đọc tiếp. OpenCode từ chối mọi yêu cầu đang chờ của một session khi một yêu cầu bị từ chối, nên `answer` hỏi trước về yêu cầu nào chưa hiện, rồi gửi các cho phép trước các từ chối, mỗi từ chối kèm lý do để lượt chạy tiếp tục. File của một lần sửa được đọc trước và sau, và thay đổi được báo lại.
- Provider `OPENCODE` (`AgentSettings`): Settings › AI có dòng OpenCode (tài khoản, Sign in to OpenCode, model dạng `provider/model` lấy từ `GET /api/model`); Sign in mở trang của lần thử và chờ tối đa mười phút, hỏi mỗi hai giây, rồi chạy agent trên OpenCode. `Engine` của dòng lệnh cũng chạy được trên nó.
- Luật (`OpenCodeEventsLawsTest`): một dòng của session khác, hoặc không phải sự kiện, không mang nghĩa gì; các delta của một khối ghép lại là văn bản của nó; một lời gọi mang tên tool được nói khi input của nó bắt đầu và kết quả nêu đúng lời gọi đó; mỗi kiểu kết thúc được đọc một lần; một model đọc ngược lại thành hai nửa; mỗi chế độ cho phép đúng điều nó nói theo luật khớp sau cùng thắng; mỗi model được liệt kê, đang bật và chưa bị bỏ, được đưa ra một lần. `SettingsTest.openCodeSignsInThroughItsOwnServer` chạy luồng đăng nhập ở chế độ headless.
- Đã kiểm tra với OpenCode 2.3.2 trên máy này: một lần ghi file ở Auto, một lần sửa được cho phép và một lệnh bị từ chối ở Ask (lượt chạy vẫn tiếp tục), nhãn tài khoản, 592 model.

## Các lựa chọn đã cân nhắc

| Lựa chọn | Token trong Lotuspad | Công sức | Kết luận |
|---|---|---|---|
| Đọc token từ cơ sở dữ liệu của OpenCode rồi gọi API của Zen | có | nhỏ | từ chối: giữ credential của người dùng, trái thiết kế và điều khoản của OpenCode |
| `generate/text` làm model | không | nhỏ | không mang được message hay tool |
| OpenCode làm backend qua `opencode serve` | không | lớn (một backend như `CodexServer`) | được chọn |
| Giữ key dán tay | key của chính người dùng | không | giữ trong lúc chờ, và cho Go |

## Hệ quả

- OpenCode chạy bằng tool, MCP server và skill của riêng nó; kiểm tra của language server và các công tắc của ADR 0082 chưa áp dụng cho nó.
- Mật khẩu của server chỉ nằm trong bộ nhớ, server bind vào `127.0.0.1`, và dừng khi Lotuspad thoát.
