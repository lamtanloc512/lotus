# Harness desktop cho một coding agent

> Bản tiếng Anh cho agent: [agent-harness.md](agent-harness.md).

Nghiên cứu để biến Lotuspad thành một harness: app desktop nơi coding agent làm việc trong một thư mục,
còn người dùng theo dõi, duyệt và xem lại. Tháng 12 năm 2026.

## Các harness hiện có làm gì

| App | Cách dựng | Thứ nó hiển thị |
|---|---|---|
| [OpenCode desktop](https://opencode.ai/docs/server/) | Là client của `opencode serve`, một server HTTP cục bộ (Hono trên Bun) có OpenAPI ở `/doc` và server-sent events (`/event`, `/global/event`); TUI, app desktop và web đều nói chuyện với cùng server | phiên, cuộc hội thoại kèm lời gọi tool, hỏi quyền, file đã đổi |
| Claude Code desktop | Agent chạy thành tiến trình cục bộ cho mỗi phiên, mặc định trong git worktree riêng (bản thiết kế lại tháng 4/2026) | các phiên song song ở sidebar, ô review với diff theo từng dòng |
| Codex app, Conductor | Mỗi agent một workspace và nhánh riêng; terminal, diff, check và pull request theo workspace | nhiều agent cùng lúc, mỗi agent có diff riêng |
| Threadlines, 1Code, Tessera, Tcode (mã nguồn mở) | Bọc các agent sẵn có (Claude Code, Codex, OpenCode, hoặc agent nói ACP) | xem trước diff, thực thi tool trực tiếp, hoàn tác việc agent đã làm |

Điểm chung:

1. **Danh sách phiên ở bên cạnh**, mỗi phiên có tiêu đề lấy từ yêu cầu đầu tiên và trạng thái (đang làm,
   chờ bạn, xong).
2. **Cuộc hội thoại là một dòng thời gian**: yêu cầu, chữ của agent, và một thẻ gọn cho mỗi lời gọi tool
   (đọc, tìm, sửa kèm `+n −m`, lệnh kèm kết quả).
3. **Duyệt ngay trong dòng chảy**: agent dừng trước khi sửa file hay chạy lệnh; thẻ cho thấy nó sẽ làm gì
   (một diff, một dòng lệnh) kèm Allow và Deny, và một chế độ cho phép một số việc mà không cần hỏi.
4. **Xem lại bằng diff**: mọi file phiên đã đổi, kèm số dòng, mở ra thành diff.
5. **Agent là một bộ máy riêng**: UI tiêu thụ một luồng sự kiện (chữ từng phần, lời gọi tool bắt đầu và
   kết thúc, kết quả, yêu cầu duyệt) và gửi lại yêu cầu, câu trả lời và lệnh dừng.

## Chọn bộ máy agent

Người dùng muốn dùng [AgentScope Java](https://github.com/agentscope-ai/agentscope-java) (framework agent
của Alibaba; bản 2.0.5 trên Maven Central, group `io.agentscope`). Nó hợp: Lotuspad viết bằng Java, và
`ReActAgent` của AgentScope đã có đủ thứ điểm 5 cần:

- `streamEvents` trả về luồng sự kiện có kiểu, gần với AG-UI: `TextBlockDeltaEvent`, `ToolCallDeltaEvent`
  và `ToolCallEndEvent`, `ToolResultTextDeltaEvent` và `ToolResultEndEvent`, `AgentEndEvent`;
- một bộ máy quyền (`PermissionMode` DEFAULT, ACCEPT_EDITS, EXPLORE, BYPASS; luật allow, deny, ask) dừng
  bằng `RequireUserConfirmEvent` và chạy tiếp với các `ConfirmResult` trong metadata của message sau;
- `interrupt(userId, sessionId)` để dừng một lượt chạy, trạng thái theo từng phiên `(userId, sessionId)`;
- model cho Anthropic, các dịch vụ tương thích OpenAI, DashScope, Gemini và Ollama dưới dạng extension.

Chúng tôi đã thử `HarnessAgent` cấp cao hơn của AgentScope trước (workspace, file system sandbox, memory,
skill, subagent) và tạm để sang bên: file system của nó ghi vào một workspace overlay nếu không cấu hình
kỹ, nó ghi log của chính nó vào thư mục dự án, và nó gọi model thêm một lần sau mỗi lượt để giữ memory. Với
một trình soạn thảo mà mục đích là "agent sửa file của bạn, bạn xem lại", một `ReActAgent` đơn giản với bộ
tool riêng làm việc thẳng trong thư mục thì gọn và dễ đoán hơn.

## Những gì đã làm

- `lotus.api`: `Cmd.stream` (một command phát message trong lúc chạy, cho sự kiện của agent) và
  `Axis.STACK` (các lớp chồng, cho dialog).
- `lotus-agent`: model phiên thuần (`AgentEvent`, `Session` với `apply`, `FileChange`, `Diff` theo dòng
  bằng thuật toán Myers), đều có luật, và `lotus.agent.scope.Agents`, cầu nối sang AgentScope với
  `ProjectTools` (`read_file`, `list_files`, `glob_files`, `grep_files`, `write_file`, `edit_file`,
  `multi_edit`, `execute`) báo nội dung trước và sau của mỗi lần ghi file, và `WebTools` (`web_fetch`: một yêu cầu
  GET tới trang http hoặc https, chỉ văn bản, đọc tối đa 2 MB; HTML đi qua hàm thuần `HtmlText`, các quyết định
  là hàm thuần của `WebPages`). `web_fetch` gửi địa chỉ ra khỏi máy, nên nó không thuộc tập chỉ đọc cũng không thuộc
  tập sửa file, và mẫu lệnh được phép không áp dụng cho nó: chế độ Ask và Edits hỏi, chế độ Plan từ chối, chế độ Auto
  chạy luôn. Client không bao giờ tự theo chuyển hướng: công cụ theo tối đa 5 lần, mỗi bước đều được kiểm tra (http
  hoặc https, không bao giờ từ https xuống http, không có user name hay mật khẩu, không đi từ máy chủ công khai tới địa
  chỉ loopback, link-local, riêng tư hay any-local, và chỉ trong cùng máy chủ và cổng của URL đã duyệt hoặc bản nâng
  http lên https của nó); chuyển hướng sang máy chủ khác kết thúc lần tải bằng một thông báo bảo model tải nó bằng lời
  gọi riêng, để người dùng duyệt. Một thời hạn chung cho mọi bước. Không chống DNS rebinding.
  Thẻ đọc JSON đầu vào của lời gọi bằng `lotus.agent.Json` (bộ đọc chặt chẽ, chỉ object ngoài cùng, khóa trùng thì lấy
  khóa cuối, so khóa sau khi bỏ escape) đúng như công cụ đọc; đầu vào không phải JSON hợp lệ được hiện nguyên văn.
- Lotuspad: chế độ Agent (phiên và thay đổi trong panel bên thu gọn được, cuộc hội thoại với thẻ tool và
  thẻ duyệt, ô soạn có chế độ và nút Stop) bên cạnh chế độ Editor; file và diff mở thành dialog trên cuộc
  hội thoại, có nút Open in Editor.

Chưa có: phiên chỉ giữ trong bộ nhớ; lệnh làm đổi file (`sed -i`, `git checkout`) không vào danh sách thay
đổi; mỗi thư mục chạy một agent một lúc; chưa có git worktree.
