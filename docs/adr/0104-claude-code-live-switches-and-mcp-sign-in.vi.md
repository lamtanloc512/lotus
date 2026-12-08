# 104. Claude Code: đổi model, effort ngay trên process đang chạy và đăng nhập MCP

> Bản tiếng Anh (agent đọc): [0104-claude-code-live-switches-and-mcp-sign-in.md](0104-claude-code-live-switches-and-mcp-sign-in.md). Sửa bản nào thì sửa cả bản kia trong cùng commit.

- **Ngày:** 2026-12-08
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Lotuspad chạy mỗi session Claude Code bằng một process `claude -p --input-format stream-json --output-format stream-json --permission-prompts host` (`lotus.agent.claude.ClaudeCode`). Có hai việc ở đây chạy kém hơn so với trong terminal. Đổi model hoặc effort thì process bị kết thúc và một process khác được khởi động bằng `--resume`: kết nối MCP và các tác vụ nền mất theo, lại tốn thêm một lần khởi động. Và một MCP server cần đăng nhập qua trình duyệt cứ kẹt ở `needs-auth` mãi, vì process không có hộp thoại `/mcp`.

## CLI cho làm được gì (Claude Code 2.1.329, thử trên chương trình thật)

- Giao thức điều khiển nhận từ host: `set_model` (`{"model"}`, trả lời bằng model đã phân giải; `default` là model mặc định của nó; model không có thì báo lỗi `Model '…' not found` và model giữ nguyên), `apply_flag_settings` (`{"settings":{"effortLevel": "high" | null}}`; null là effort riêng của model), `set_permission_mode` (`{"mode"}`), `set_max_thinking_tokens`, `mcp_status` (`{"mcpServers":[{"name","status","error",…}]}`), `mcp_authenticate` (`{"serverName"}`) và `mcp_reconnect` (`{"serverName"}`).
- Lệnh đổi được ghi ngay trước một tin nhắn của người dùng thì áp dụng cho lượt của tin nhắn đó: các dòng được xử lý theo thứ tự.
- `system/init` liệt kê `mcp_servers` với `status` là một trong `connected`, `pending`, `needs-auth`, `failed`, `disabled`.
- `mcp_authenticate` trả lời `{"authUrl", "requiresUserAction": true, "callbackExpected": true, "redirectScheme": "localhost", "callbackPort", "state"}` và không mở trình duyệt. Process lắng nghe trên `localhost` để trình duyệt quay về, tự lưu token và kết nối lại server. Một connector của claude.ai trả lời bằng một trang và `callbackExpected: false`. Server mà nó không biết thì báo lỗi `Server not found: …`.
- `claude mcp login <name>` đăng nhập từ terminal.

## Quyết định

1. **Lệnh đổi đi tới process đang chạy.** `ClaudeCode.proc` chỉ khởi động lại process khi đổi thư mục, đổi mức tin cậy của dự án hoặc đổi cờ thiết lập. Đổi model là `set_model`, đổi effort là `apply_flag_settings` với `effortLevel`, đổi chế độ là `set_permission_mode` (như trước). Mỗi lệnh được ghi trước request mà nó áp dụng. Lệnh đổi mà Claude Code từ chối thì được nói trong lượt dưới dạng một ghi chú ("Claude Code could not switch to …"), và model hoặc effort của process được đánh dấu là không chắc, nên request kế tiếp hỏi lại. Model để trống là `default`; effort để trống là `null`, tức effort riêng của model.
2. **Các request là giá trị.** `Control.Request` là một kiểu sealed (`Mode`, `Model`, `Effort`, `Status`, `Authenticate`, `Reconnect`) có `render` và `readRequest`. `Control.servers` đọc câu trả lời của status và `Control.signIn` đọc câu trả lời của authenticate, cả hai thành `lotus.agent.McpStatus` (server, trạng thái, lỗi). `ClaudeEvents.Listed.servers()` cho các trạng thái trong dòng init.
3. **Đăng nhập chạy trong một process phụ.** Process của session chỉ đọc các dòng của nó khi một lượt đang chạy, nên đăng nhập không dùng nó. `ClaudeCode.signIn(root, server, open, patience)` khởi động một Claude Code ngắn hạn trong thư mục, với các cờ của session. Nó không được gửi cuộc hội thoại nào nên không gọi model. Process phụ được hỏi `mcp_authenticate`, và trang đăng nhập được trao cho `open`, mà pad mở trong trình duyệt. Sau đó cứ hai giây process phụ được hỏi `mcp_status` cho tới khi server rời `needs-auth` hoặc hết năm phút. Với connector của claude.ai, mỗi lần còn được gửi thêm `mcp_reconnect`. Khi server đã kết nối, mọi process session đang sống được gửi `mcp_reconnect` cho nó, nên các session dùng được nó từ bước kế tiếp mà không phải khởi động lại. `ClaudeCode.checkMcp(root)` hỏi `mcp_status` một process phụ như vậy, chờ tối đa 15 giây cho các server đang `pending`. `ClaudeCode.mcpServers(root)` cho biết điều dòng init, lần kiểm tra hoặc lần đăng nhập gần nhất trong thư mục đã nói.
4. **Lotuspad không bao giờ thấy token.** Nó chỉ xử lý địa chỉ của trang và trạng thái của server. Trình duyệt quay về bộ lắng nghe của chính Claude Code, và Claude Code giữ đăng nhập trong kho của nó.
5. **Pad.** `AgentPort` có thêm `claudeMcp`, `checkClaudeMcp` và `signInClaudeMcp`; `ScopeAgents` phục vụ chúng bằng Claude Code đã cài. `McpSignIns` là một giá trị giữ trong `Chat`: các server của mỗi thư mục là gì, các server đang có đăng nhập chạy, các thư mục đang có lần kiểm tra chạy, và các thư mục mà thẻ đã bị đóng. Mọi thứ đổi qua message (`Look`, `Check`, `Seen`, `SignIn`, `Opened`, `SignedIn`, `Dismiss`, `InTerminal`), và việc chạy là các `Cmd`. Cuối mỗi lượt và mỗi lần đọc thiết lập (`Customize.read`) đều xem lại.
   - **Session.** Dưới cuộc hội thoại của một session Claude Code, một thẻ cho biết có bao nhiêu server đang chờ đăng nhập, kèm nút Sign in cho ba server đầu và một nút đóng. Thẻ đã đóng hiện lại khi các server đang chờ thay đổi.
   - **Settings › Skills & MCP.** Trang có một dòng với nút Sign in cho mỗi server đang chờ, và Check sign-ins (hoặc Check again). Hàng của server đang chờ có nút Sign in riêng; server của một plugin được khớp dưới tên Claude Code gọi, `plugin:<plugin>:<server>`.
   - **Phản hồi.** Mở trang thì hiện một thông báo. Kết thúc nói Signed in, Still waits hoặc Did not connect. Đăng nhập thất bại, hoặc không bao giờ xong, thì đưa ra Sign in in a terminal, chạy `claude mcp login '<server>'` trong một tab terminal ở thư mục đó.

## Số đo

Cùng bốn lượt ngắn được chạy hai lần trên CLI thật (`sonnet` ở effort medium, không có MCP server, mỗi lần chạy có một đoạn cuối system prompt mới): một lần khởi động lại và `--resume` cho mỗi lần đổi, như trước, một lần gửi lệnh đổi ngay trên process đang chạy. Các con số là `usage` của `result` mỗi lượt:

| Turn | Cache read, restart | Cache read, live | Seconds, restart | Seconds, live |
|---|---|---|---|---|
| first after switching to haiku | 11,853 | 11,853 | 4.4 | 3.6 |
| first after switching back to sonnet | 32,361 | 32,363 | 4.0 | 3.2 |
| first after effort medium → high | 36,491 | 36,790 | 4.4 | 3.7 |

Prompt cache nằm ở phía API và khoá theo văn bản của request. Cuộc hội thoại được resume gửi cùng văn bản, nên khởi động lại không mất cache: lượng đọc như nhau trong phạm vi sai số. Đổi ngay trên process tiết kiệm một lần khởi động process, ở đây khoảng 0,7 giây mỗi lần đổi, và nhiều hơn khi có MCP server phải kết nối. Nó còn giữ kết nối MCP, các server đã đăng nhập và các tác vụ nền của process, những thứ mà khởi động lại đã kết thúc.

## Luật

`ControlLawsTest`: một request đọc lại từ chính cách render của nó thì là chính nó; một chế độ quyền gọi lại đúng chế độ đó; các server đọc lại được từ câu trả lời status và từ dòng init (không kèm lỗi, vì init không mang lỗi); model để trống render thành `default` và effort để trống render thành null. `McpSignInsTest`: thứ đang chờ là thứ thấy lần cuối, theo thứ tự; kết quả của một lần đăng nhập áp hai lần chỉ có tác dụng một lần và giải phóng server của nó; thẻ đã đóng vẫn đóng khi cùng các server đó còn chờ và hiện lại khi chúng thay đổi. `ClaudeCodeTest` chạy `claude` giả: lệnh đổi đi tới một process duy nhất trước request, model bị từ chối được nói ra và hỏi lại, đăng nhập mở trang, kết nối và reconnect process của session, đăng nhập bị từ chối thì thất bại kèm lý do của Claude Code, và một lần kiểm tra liệt kê các server. `SetupViewTest` chạy các nút của trang headless.

## Chưa kiểm chứng

Chưa chạy một lần đăng nhập đầy đủ qua trình duyệt vào một OAuth server thật, vì nó cần tài khoản của một người. `mcp_authenticate` đã chạy với một server thật (Figma) và trả về trang của nó cùng cổng callback. Những gì xảy ra sau khi trình duyệt quay về, việc process phụ kết nối lại và việc `mcp_reconnect` đọc token đã lưu trong process của một session, đến từ mã nguồn và tài liệu của CLI chứ không từ một lần chạy.
