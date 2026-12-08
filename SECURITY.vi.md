# Bảo mật

## Báo lỗi bảo mật

Hãy báo lỗ hổng một cách riêng tư, không đăng trong issue công khai: mở
[lamtanloc512/lotus-ui](https://github.com/lamtanloc512/lotus-ui), chọn **Security › Report a vulnerability**
(báo cáo lỗ hổng riêng tư của GitHub). Nêu rõ bạn thấy gì, phiên bản nào và cách tái hiện. Người bảo trì sẽ đọc báo
cáo và trả lời khi có bản sửa hoặc câu hỏi; đây là dự án beta do một người làm nên không hứa thời gian phản hồi.

## Phiên bản được hỗ trợ

Chỉ bản beta mới nhất được sửa lỗi (xem [releases](https://github.com/lamtanloc512/lotus-ui/releases)). Hãy cập nhật
trước khi báo lỗi chỉ xảy ra ở bản cũ.

## Lotuspad làm gì: mô hình an toàn

Lotuspad là trình soạn code có agent lập trình, có thể đọc file, sửa file và chạy lệnh trên máy bạn. Việc nó hỏi trước
hay không tùy chế độ của phiên và backend chạy agent.

| Chế độ | Agent riêng (AgentScope) | Backend Claude Code | Backend Codex |
|---|---|---|---|
| Plan | chỉ đọc; không đổi gì | chế độ `plan` của Claude Code | sandbox `read-only` |
| Ask | đọc tự do; hỏi trước mọi lần sửa và chạy lệnh; lệnh chạy trong sandbox | `default`: hỏi trước khi sửa, chạy lệnh, tải | sandbox `read-only` |
| Edits | sửa file trong thư mục không hỏi; lệnh thì hỏi và chạy trong sandbox | `acceptEdits`: sửa file trong thư mục không hỏi, còn lại hỏi | sandbox `workspace-write` |
| Auto | chạy mọi thứ không hỏi; lệnh chạy **trong sandbox** | `auto`: bộ phân loại của Claude Code cho việc an toàn chạy và hỏi phần còn lại | sandbox `workspace-write`, có mạng |

- Lệnh của agent riêng chạy qua `/bin/bash` dưới tên bạn, bên trong sandbox của hệ điều hành (ADR 0103): Seatbelt
  (`sandbox-exec`) trên macOS, bubblewrap (`bwrap`) trên Linux. Lệnh được đọc file của bạn, trừ bí mật (`~/.ssh`,
  `~/.aws`, `~/.gnupg`, keychain và keyring, `~/.netrc`, `~/.git-credentials`, và `agent.properties`, `secrets.json`
  của Lotuspad); chỉ được ghi trong thư mục dự án, `.git` của repository, các thư mục tạm và các cache của công cụ build
  và quản lý gói (`~/.m2`, `~/.gradle`, `~/.npm`, `~/.pnpm-store`, `~/.yarn`, `~/.cargo/registry` và
  `~/.cargo/git`, `~/go/pkg`, `~/.cache`, và `~/Library/Caches` trên macOS); được dùng mạng trừ khi bạn tắt. Vì vậy một
  lệnh độc hại có thể đổi những gì các cache đó chứa (một gói đã tải) cho những lần build sau ở ngoài sandbox. Bạn có
  thể thêm thư mục ở Settings › Agent › Safety › Writable folders; thư mục nào chính là, nằm trong hoặc chứa một bí mật
  (`~`, `~/.ssh`) sẽ bị bỏ ra, nên không thiết lập nào mở được khóa của bạn. Cache hay thư mục nào là một link thì bị bỏ
  ra, và chính các thư mục được ghi không thể bị xóa hay đổi tên, nên lệnh không thể thay một thư mục bằng link tới file
  của bạn. Trong dự án, lệnh không ghi được những gì Lotuspad hay git sẽ chạy ngoài sandbox: `.lotuspad/`,
  `.claude/settings*.json`, `.mcp.json`, `config` và `hooks` của repository (và thư mục mà `core.hooksPath` chỉ tới).
  Các lệnh git của chính Lotuspad không chạy chương trình `core.fsmonitor` nào. Sandbox bật ở mọi chế độ, kể cả Auto;
  tắt nó trong Settings › Agent › Safety.
- Lệnh bị sandbox chặn chỉ được chạy ngoài sandbox qua `execute_outside_sandbox`, công cụ này luôn hỏi bạn trước, kể cả
  ở Auto; "allow" của một hook không trả lời thay cho nó. Nhấn Allow là cho đúng một lệnh đó chạy với toàn quyền của bạn.
- Nơi không có sandbox (Windows, hoặc Linux không có `bwrap` chạy được), session báo một lần và lệnh chạy với toàn
  quyền của bạn như trước. Khi đó ở chế độ Auto, không có gì chắn giữa lỗi của mô hình (hoặc lời chèn vào qua file hay
  trang web nó đọc) và máy của bạn. Ngay cả trong sandbox, một lượt Auto vẫn có thể đổi mọi thứ trong dự án. Hãy dùng
  Ask hoặc Edits cho dự án bạn không tin, và chỉ dùng Auto cho thư mục có thể mất.
- Hook vòng đời (ADR 0102: của bạn trong `~/.lotuspad/hooks.json`, nhập từ `~/.claude/settings.json`, và settings
  `.claude` cùng `.lotuspad/hooks.json` của dự án đã tin cậy) chạy với quyền của bạn, ngoài sandbox, như Claude Code
  chạy chúng. Hook và máy chủ MCP của một dự án (`.lotuspad/hooks.json`, `.lotuspad/mcp.json`, `.claude/settings*.json`,
  `.mcp.json`) chỉ chạy khi bạn đã tin cậy file đúng như hiện có; dự án vừa clone sẽ hỏi trước, và file đã đổi thì hỏi lại.
- Quy tắc bạn cho phép trong Cài đặt (`Permissions`) cho các lệnh khớp chạy không hỏi ở mọi chế độ trừ Plan.
- Backend Claude Code và Codex chạy như chính các chương trình đó: sandbox, quyền và hook của chúng áp dụng
  (`~/.claude`, `.claude`, `~/.codex`); Lotuspad không nới rộng trừ khi bạn nhấn Allow trên một thẻ (ví dụ cho sandbox
  ghi `.git`).
- Plugin, máy chủ MCP và skill bạn thêm là code và chỉ dẫn bạn chọn tin; máy chủ MCP hay hook của plugin chạy với quyền
  của bạn.

## Bí mật được lưu ở đâu

Khóa API bạn nhập trong Cài đặt được lưu dạng văn bản thường trong `~/.lotuspad` (`agent.properties`), file chỉ bạn
đọc được (quyền 600 nơi hệ thống hỗ trợ). Chúng không được mã hóa. Khóa cũng có thể lấy từ biến môi trường
`ANTHROPIC_API_KEY` hoặc `OPENAI_API_KEY`. Codex và Claude Code giữ đăng nhập của riêng chúng; Lotuspad không giữ
thông tin đăng nhập của các tài khoản đó. Các cuộc hội thoại cũng nằm trên đĩa trong `~/.lotuspad` và có thể chứa những
gì agent đã đọc, kể cả bí mật trong file của bạn.

## Bản phát hành

Bản macOS và Windows chưa được ký (xem README trong mỗi gói tải). Hãy đối chiếu file `SHA256SUMS` của bản phát hành với
file bạn đã tải.
