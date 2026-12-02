# Những khoảng trống của Lotuspad: code editor thực thụ và môi trường agentic

> Bản tiếng Anh cho agent: [lotuspad-gaps.md](lotuspad-gaps.md).

Những gì Lotuspad còn thiếu so với [Zed](https://zed.dev) (code editor) và [opencode](https://opencode.ai)
(môi trường phát triển agentic). Tháng 12 năm 2026, tại commit `a1c3d76`.

Cách làm: đọc `lotus-pad`, `lotus-agent` và phần editor trong `lotus-core`, `lotus-api`, rồi tìm trong mã
nguồn theo từ khóa. App chưa được chạy để lập danh sách này, nên một tính năng có sẵn dưới tên khác có thể
bị ghi nhầm là thiếu. Hãy đối chiếu từng mục với mã trước khi làm.

Ba thứ nền tảng còn thiếu: mô hình văn bản cho editor, git và terminal trong app, và lưu trữ phiên agent.

## Thay đổi từ khi lập danh sách

Cập nhật 2026-12-02. Ba việc đã đóng hoặc làm thay đổi một số mục; từng mục được ghi chú ngay bên dưới.

- `main` lên `f0e509b`: panel bên của agent thành Projects (mọi thư mục đã mở, giữ qua các lần chạy, kèm
  nhánh git và các worktree của repository). Đọc từ commit, chưa kiểm tra bằng tay.
- Nhánh `integrate/haiku-batch` (tại `8f1d94c`, tách từ `f0e509b`, sau đó đã merge vào `main`)
  chứa đợt task nhỏ đầu tiên: lệnh dòng, Go to Line, tool `multi_edit`, thêm file chỉ dẫn cho agent, và
  bốn request language server nữa. Các nhánh `task/*` của đợt đó đã merge vào đây và đã xóa. Danh sách
  task và trạng thái nằm ở [lotuspad-plan.vi.md](lotuspad-plan.vi.md).
- Nhánh `integrate/sonnet-batch` (**đã merge vào `main` tại `48df2cf`**, chưa push) chứa mọi thứ
  đã làm: nhánh ở trên, đợt hai (`integrate/wave2`) và bốn task của đợt ba. Ngoài các mục được ghi chú
  bên dưới, nó thay đổi những mục sau:
  - A5: tự đóng ngoặc và nháy, ngoặc khớp (⌃M nhảy tới) và toggle comment (⌘/) đã xong.
  - A10: rename symbol (⇧F6) và code actions (⌥Enter) đã xong. Còn inlay hints và semantic tokens.
  - A14: regex, phân biệt hoa thường, whole word và tìm trong vùng chọn đã xong.
  - A16: lệnh, keymap và menu bar là dữ liệu trong một registry (`PadCommands`). Chưa có palette và chưa
    có file keymap cho người dùng.
  - A17: Go to Symbol trong file (⇧⌘O) và trong dự án (⌘T) đã xong. Go to Line là ⌘L, không phải ⌃G.
  - A2, A9, A18, A19: đã có quyết định và các kiểu thuần (`Rope`, `Delta`, `Change`; chọn tree-sitter;
    `lotus-git`; `lotus-process` và bộ phân tích VT). Chưa có gì trong số đó hiện ra trong app.
  - B1: phiên được lưu trong `~/.lotuspad/sessions` và mở lại từ History. Model không nhớ phiên được mở
    lại.
  - B7: `web_fetch` đã xong.

Một mục đã sai ngay khi viết: B14 nói các provider khác phải sửa file properties. Màn hình settings đã có
sẵn Anthropic, OpenAI-compatible (kèm địa chỉ) và Codex.

## A. So với Zed (code editor)

### Lõi editor (`Node.Editor`, `Interaction.Area`, `TextEdit`)

1. **Một caret duy nhất.** Chưa có multi-cursor, chọn theo cột, hay "chọn lần xuất hiện kế tiếp" (⌘D).
2. **Văn bản là một `String`.** Mỗi phím gõ gửi cả chuỗi qua `onChange`, undo lưu snapshot cả `TextEdit`,
   và file bị chặn ở 16 MB (`Disk.MAX_BYTES`). Cần rope hoặc piece table và undo theo delta.
3. **Không soft wrap.** Mỗi dòng văn bản là một dòng màn hình, nên Markdown và dòng dài khó đọc.
4. **Không code folding.**
5. **Không có lệnh ngoặc và comment**: tự đóng ngoặc, tô cặp ngoặc khớp, nhảy tới nó, toggle comment (⌘/).
6. ~~Không có lệnh dòng~~ **Đã xong**: di chuyển (⌥↑ ⌥↓), nhân đôi (⇧⌥↑ ⇧⌥↓),
   xóa (⇧⌘K) và nối dòng (⌃J, chỉ macOS).
7. **Không split pane.** Mỗi lúc chỉ hiện một editor, và tab không kéo để sắp xếp lại được.
8. **Chỉ UTF-8.** Chưa chọn được encoding, chưa xem được ảnh hay file nhị phân.

### Cú pháp

9. **Năm lexer viết tay** (`c`, `hash`, `json`, `md`, `xml`) cùng bảng từ khóa (`Languages`). Chưa có
   tree-sitter hay grammar TextMate (mới nhập được *theme* TextMate). Vì vậy thiếu tô màu chính xác,
   outline, chọn theo nút cú pháp, và ngôn ngữ nhúng (JSX, khối code trong Markdown).

### Language server

`LanguagePort` có completion, hover, definition, references, format và diagnostics.

10. **Thiếu các request**: rename symbol, code actions và quick fix, document và workspace symbols
    (outline, ⌘T), inlay hints, semantic tokens. **Đã xong**: signature help
    (⇧⌘Space, và sau `(` hoặc `,`), document highlight, go to implementation (⌘F12) và type (⌥F12).
    Signature help chưa tô tham số đang nhập.
11. **Đồng bộ nguyên văn bản.** `change(...)` gửi cả text; chưa có incremental sync.
12. **Không tự cài server cho người dùng** (chỉ gợi ý như `brew install jdtls`), và dự án không cấu hình
    được server của mình.
13. **Không format on save**, không `.editorconfig`, không cắt khoảng trắng cuối dòng.

### Tìm kiếm và điều hướng

14. **Find là plain text, không phân biệt hoa thường** (`Search`). Chưa có regex, whole word, phân biệt hoa
    thường, hay tìm trong vùng chọn.
15. **Không tìm và thay thế trên toàn dự án.** Chỉ agent có `grep_files`.
16. **Không command palette, không chỉnh được keymap, không Vim mode.**
17. **Không breadcrumbs, outline panel hay go to symbol.** Go to Line (⌘L, `dòng` hoặc `dòng:cột`) **đã xong**; danh sách dự án gần đây đến từ `f0e509b` (panel Projects).

### Git

18. **Không có gì trong editor**: dấu diff ở gutter, blame, panel staging và commit, đổi nhánh, trạng thái
    git trên cây thư mục, diff với HEAD đều chưa có. Từ `f0e509b`, panel Projects hiện nhánh của dự án và
    các worktree của nó, và mở một worktree làm thư mục làm việc; chỉ có vậy.

### Terminal, task, debug

19. **Không terminal tích hợp.** "Open in Terminal" mở một app khác.
20. **Không task runner, không chạy test, không debugger (DAP).**

### Nền tảng

21. **Không autosave, không hot exit.** Thoát app là mất tab chưa lưu và bố cục cửa sổ.
22. **Một cửa sổ, một thư mục.** Chưa có multi-root workspace hay cửa sổ thứ hai.
23. **Không có extension.** Ngôn ngữ và theme được biên dịch sẵn, trừ theme nhập vào.
24. **Chỉ đóng gói cho macOS**, chưa ký, chưa có updater; accessibility còn ở kế hoạch (`lotus.platform`).
25. **Không có AI inline**: chưa có edit prediction hay inline assist (⌘K trên vùng chọn).

## B. So với opencode (môi trường agentic)

### Phiên làm việc

1. **Phiên nằm trong bộ nhớ.** Thoát app là mất; chưa resume, fork, share hay export.
2. **`Compact` không nén gì.** Nó mở một phiên mới (`h.fresh(...)`). Chưa tóm tắt ngữ cảnh, chưa tự
   compact khi gần đầy.
3. **Không checkpoint, undo hay revert.** `FileChange` giữ text trước và sau, nhưng chưa hoàn tác được
   theo lượt hay theo file, và chưa chấp nhận hay từ chối từng hunk.
4. **Thay đổi qua shell không được ghi nhận**: `sed -i` và `git checkout` không vào danh sách thay đổi
   (xem `agent-harness.vi.md`).
5. **Không tự tạo worktree cho phiên**, nên các phiên chưa tự chạy song song cách ly. Từ `f0e509b` người
   dùng mở được một worktree có sẵn làm thư mục làm việc, và phiên đã bắt đầu thì giữ thư mục của nó. Chưa
   kiểm tra việc hai phiên ở hai worktree có chạy cùng lúc được không.
6. **Không xếp hàng tin nhắn** khi agent đang chạy, và chưa sửa hay gửi lại được tin nhắn cũ.

### Công cụ

7. **Bảy tool**: `read_file`, `list_files`, `glob_files`, `grep_files`, `write_file`, `edit_file`,
   `execute`. Thiếu: web fetch và search, todo list, lệnh chạy nền (dev server). Tool thứ tám,
   `multi_edit` (nhiều thay thế trong một file, tất cả hoặc không gì), **đã xong**.
8. **Agent không dùng language server.** Diagnostics sau khi sửa, definition và references đã có trong
   editor nhưng chưa đưa cho agent.
9. **Không MCP.**
10. **Không subagent, không agent tùy biến** (build, plan, review, mỗi loại có prompt, quyền và model
    riêng). Hiện có bốn mode quyền.
11. **Không skills, không slash command hay custom command.**

### Ngữ cảnh và đầu vào

12. **Chưa đọc `AGENTS.md` trong thư mục con.** **Đã xong**: đọc
    `~/.lotuspad/AGENTS.md` của người dùng trước, rồi `AGENTS.md` ở gốc, hoặc `CLAUDE.md` ở gốc khi không
    có.
13. **Không đính kèm ảnh.** Mention là một file hoặc thư mục: chưa có vùng chọn, diagnostics, symbol hay
    git diff.

### Model và quyền

14. **Chưa hiện chi phí**, chỉ có token. (Đã sửa: màn hình settings có sẵn Anthropic, OpenAI-compatible
    kèm địa chỉ, và Codex. Provider ngoài ba loại đó cần thêm dependency.)
15. **Backend Codex không bao giờ hỏi** (xem `Codex.java`), nên hai backend hành xử khác nhau.
16. **Quyền là các pattern lệnh.** Chưa có luật theo tool hay đường dẫn, chưa có "luôn cho phép" trên thẻ
    approval, chưa có sandbox.
17. **Không có hooks** (chạy formatter hay test sau khi sửa).

### Kiến trúc

18. **Agent chạy trong tiến trình UI.** Chưa có server, chế độ headless hay dòng lệnh như
    `opencode serve`, và chưa có ACP để chạy agent khác.
19. **Phần review còn mỏng.** Diff mở trong dialog: chưa có diff nhiều file, comment theo dòng gửi lại
    agent, hay commit và pull request từ một phiên.

## Thứ tự gợi ý

Các task, cỡ của chúng và ai đang làm gì nằm trong [lotuspad-plan.vi.md](lotuspad-plan.vi.md).

1. **Nền editor**: buffer rope và undo delta, multi-cursor, soft wrap, ngoặc và comment, find regex, tìm
   toàn dự án, command palette.
2. **Nền agent**: lưu phiên, revert theo lượt, compact thật, đưa diagnostics của language server cho
   agent, MCP.
3. **Git và terminal tích hợp**: mở đường cho worktree, review, commit và lệnh chạy nền.
4. **Tree-sitter và phần LSP còn lại**: rename, code actions, symbols, incremental sync.
5. **Subagent, skills, slash command, extension, bản đóng gói cho Windows và Linux.**
