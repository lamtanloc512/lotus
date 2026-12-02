# Spike: Codex hỏi trước khi làm (tác vụ 3.16)

> Bản tiếng Anh: [codex-approvals.md](codex-approvals.md). Đổi bản này thì đổi bản kia trong cùng commit.

## Câu hỏi

Lotuspad chạy Codex bằng `codex exec --json` (xem `agent-harness.vi.md`). Chế độ đó không bao giờ dừng lại hỏi:
Ask và Plan chạy chỉ đọc, Edits và Auto được ghi. Codex có thể dừng ở một lệnh hay một lần sửa, hiện thẻ duyệt,
rồi làm tiếp theo câu trả lời của người dùng, như backend AgentScope không?

## Kết quả

Không được với `codex exec`: nó không có cách nhận câu trả lời giữa chừng. Được với **`codex app-server`**, giao
thức JSON-RPC mà các extension IDE của Codex dùng (Codex CLI 0.173.0, còn đánh dấu thử nghiệm). Đã kiểm tra ở đây:

- `codex app-server` đọc và ghi mỗi dòng một thông điệp JSON-RPC qua standard input và output.
- `initialize` (`clientInfo`), rồi thông báo `initialized`, rồi `thread/start` với `cwd`, `approvalPolicy`
  (`on-request`) và `sandbox` (`workspace-write`) được trả lời ngay, không cần tài khoản đã đăng nhập: id của
  thread, model của nó và file rollout.
- `codex app-server generate-json-schema` ghi toàn bộ giao thức dưới dạng JSON Schema. Những phần Lotuspad cần:

| Chiều | Method | Dùng để |
|---|---|---|
| client → server | `turn/start` (`threadId`, `input`, `model`, `effort`, `approvalPolicy`, `sandboxPolicy`) | gửi một yêu cầu |
| client → server | `turn/interrupt` | Stop |
| client → server | `thread/resume` | tiếp tục thread sau khi khởi động lại (tác vụ 3.2, theo cách của Codex) |
| client → server | `thread/compact/start`, `thread/revert` | nén và rewind phía Codex |
| client → server | `model/list` | bộ chọn model của Codex |
| server → client | `item/started`, `item/completed`, `item/agentMessage/delta`, `item/reasoning/textDelta`, `item/commandExecution/outputDelta`, `turn/plan/updated`, `thread/tokenUsage/updated`, `turn/completed` | hội thoại, truyền dần |
| server → client (request) | `item/commandExecution/requestApproval` (`command`, `cwd`, `reason`, `itemId`) | hỏi trước một lệnh |
| server → client (request) | `item/fileChange/requestApproval` (`itemId`, `reason`, `grantRoot`) | hỏi trước một lần sửa |

Câu trả lời cho một yêu cầu duyệt là một quyết định: `accept`, `acceptForSession`, `decline` hoặc `cancel` (lệnh
còn nhận `acceptWithExecpolicyAmendment`, khớp với "Always allow").

Chưa kiểm tra: trọn một lượt và một lần duyệt thật, vì cần tài khoản đã đăng nhập; container này không có.

## Quyết định

Làm một trình chạy Codex thứ hai trên `codex app-server` (tác vụ mới 3.16b) và giữ `codex exec` làm phương án dự
phòng cho Codex bản cũ:

- Mỗi thư mục một tiến trình app-server, do một engine giống `Codex` giữ (vỏ OOP); một bộ đọc thuần đổi các thông
  báo của nó thành `AgentEvent`, như `CodexEvents` làm cho `codex exec`.
- Yêu cầu duyệt từ server thành `AgentEvent.Approval`; `AgentPort.answer` gửi phản hồi JSON-RPC với `accept` hoặc
  `decline` (`acceptForSession` cho "Always allow").
- Các chế độ ánh xạ sang `approvalPolicy`: Ask hỏi cả lệnh lẫn sửa file, Edits chỉ hỏi lệnh, Plan chạy chỉ đọc,
  Auto không bao giờ hỏi.
- `thread/resume` thay cho việc phát lại hội thoại với Codex, và `model/list` điền bộ chọn model.

Rủi ro: giao thức còn thử nghiệm và đã đổi giữa các bản (có method bị đổi tên trong 0.17x), nên bộ đọc phải bỏ qua
những gì nó không biết và trình chạy phải kiểm tra câu trả lời của `initialize`.
