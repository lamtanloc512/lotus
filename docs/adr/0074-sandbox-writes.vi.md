# 74. Cho sandbox của backend ghi .git

> Bản tiếng Anh: [0074-sandbox-writes.md](0074-sandbox-writes.md). Giữ hai bản đồng nhất trong cùng một commit.

- **Ngày:** 2026-12-05
- **Trạng thái:** Đã chấp nhận

## Bối cảnh

Codex chạy lệnh trong một sandbox. Lotuspad khởi động nó với `sandbox_mode = "workspace-write"` ở Edits và Auto
(`Codex.sandbox`, `CodexServer.sandboxPolicy`). Sandbox này cho Codex ghi thư mục nhưng giữ `.git` của repository ở chế
độ chỉ đọc. Vì vậy tạo nhánh, worktree hay commit đều thất bại với `cannot lock ref … unable to create directory for
.git/refs/heads/…` hoặc `Operation not permitted`. Lotuspad còn đặt `approval_policy = "never"` ở Auto, nên Codex
không thể xin thêm quyền và phải đi đường vòng, ví dụ clone sang `/tmp`. Codex chỉ ghi được một thư mục khi
`config.toml` của nó liệt kê thư mục đó trong `[sandbox_workspace_write] writable_roots`. `sandboxPolicy` của mỗi lượt
app-server thay thế danh sách này, nên lượt nào không mang theo danh sách thì mất nó.

Sandbox của Claude Code, khi người dùng bật, từ chối `.git/hooks` và `.git/config`, và chỉ ghi thêm những gì
`sandbox.filesystem.allowWrite` trong `settings.json` cho phép. Agent riêng của Lotuspad chạy lệnh với quyền của người
dùng, không có sandbox.

## Quyết định

- **Nhận diện.** Một kết quả tool **thất bại** có một dòng nhắc `.git` kèm lời từ chối (`Operation not permitted`,
  `Read-only file system`, `cannot lock`, `unable to create`, …) là một lần ghi `.git` bị chặn
  (`SandboxWrites.deniedGit`). Lệnh đã chạy xong thì không bao giờ bị hỏi.
- **Hỏi ngay trong hội thoại.** Khi backend của phiên chạy lệnh trong sandbox (`AgentPort.sandboxSettings`:
  `config.toml` của Codex, `settings.json` của Claude Code, không có với agent riêng của Lotuspad), một thẻ dưới hội
  thoại báo agent không ghi được `.git` của repository, kèm hai nút **Allow** và **Not now** (`HarnessView.gitAsk`).
  Mỗi phiên chỉ hỏi một lần trong một lần chạy (`Harness.Layout.gitAsks`). Đã trả lời thì không hỏi lại.
- **Allow ghi vào settings của chính backend.** `AgentPort.allowGitWrites` tìm `.git` dùng chung bằng
  `git rev-parse --git-common-dir` (`SandboxWrites.gitDir`) rồi thêm nó vào `writable_roots` (`Codex.allowWrites`,
  `CodexSandbox.allow`) hoặc vào `sandbox.filesystem.allowWrite` (`ClaudeCode.allowWrites`, `ClaudeSandbox.allow`).
  File được ghi lại toàn bộ qua một file bên cạnh. File là liên kết thì được ghi qua liên kết. File mà Lotuspad không
  đọc được an toàn (bảng TOML inline, thành phần JSON khác kiểu) thì không bao giờ bị ghi đè, và người dùng được báo cần
  thêm gì. Thiết lập này giữ cho mọi lần chạy sau, trong Lotuspad hay trong terminal. Phiên ghi chú nơi đã ghi và gửi
  `Harness.RETRY_GIT` để agent thử lại (xếp hàng nếu lượt vẫn đang chạy).
- **Mỗi lượt mang theo các thư mục.** Mỗi lượt app-server đọc `writable_roots` (chỉ đường dẫn tuyệt đối,
  `Codex.writableRoots`) và gửi chúng trong `sandboxPolicy.writableRoots`. `codex exec` tự đọc file.

Luật: `CodexSandboxLawsTest` (đọc lại đúng các thư mục đã ghi, `allow` thêm vào cuối, lũy đẳng và giữ mọi dòng khác),
`ClaudeSandboxLawsTest` (tương tự với `allowWrite`, giữ mọi thành phần khác), `SandboxWritesTest` (lời từ chối như git
và shell in ra, ghi lại qua liên kết), `SandboxAskTest` (hỏi, cho phép rồi thử lại, Not now, không có sandbox).

## Hệ quả

- Từ đó `.git` của repository ghi được với sandbox của backend đó, cả khi Lotuspad chạy lẫn khi chạy trong terminal.
  Đó là lớp bảo vệ người dùng bỏ đi, một lần, khi nhấn Allow.
- Worktree tạo ngoài thư mục (`../x`) vẫn cần cho phép thư mục đích. Lotuspad chỉ đề nghị `.git`.
- Agent riêng của Lotuspad không bao giờ hỏi, vì không có gì sandbox nó.
