# 83. Đăng nhập OpenCode mà không giữ token của nó

> Bản tiếng Anh: [0083-opencode-sign-in.md](0083-opencode-sign-in.md). Giữ hai bản đồng bộ trong cùng một commit.

- **Ngày:** 2026-12-06
- **Trạng thái:** Đề xuất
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
3. Tài khoản sau đó được dùng bằng cách chạy agent **trên OpenCode**: một backend thứ tư (provider `OPENCODE`) điều khiển session của `opencode serve` như `CodexServer` điều khiển thread của Codex, với sự kiện của nó thành `AgentEvent` và yêu cầu quyền của nó thành thẻ duyệt. Thiết lập của nó lấy từ ADR 0082 như các backend khác.
4. Khi backend đó chưa có, Settings vẫn giữ key dán tay cho OpenCode Zen và Go; nút Sign in không hiện, vì một tài khoản đã đăng nhập mà Lotuspad không dùng được sẽ gây hiểu lầm. OpenCode Go dù sao cũng giữ key: nó không có đăng nhập bằng trình duyệt.

## Các lựa chọn đã cân nhắc

| Lựa chọn | Token trong Lotuspad | Công sức | Kết luận |
|---|---|---|---|
| Đọc token từ cơ sở dữ liệu của OpenCode rồi gọi API của Zen | có | nhỏ | từ chối: giữ credential của người dùng, trái thiết kế và điều khoản của OpenCode |
| `generate/text` làm model | không | nhỏ | không mang được message hay tool |
| OpenCode làm backend qua `opencode serve` | không | lớn (một backend như `CodexServer`) | được chọn |
| Giữ key dán tay | key của chính người dùng | không | giữ trong lúc chờ, và cho Go |

## Hệ quả

- Lotuspad chưa đổi gì cho tới khi backend OpenCode được làm; ADR này ghi lại spike để việc đó bắt đầu từ dữ kiện.
- Backend đó phải giữ mật khẩu của server chỉ trong bộ nhớ, bind vào `127.0.0.1`, và dừng server khi Lotuspad thoát.
