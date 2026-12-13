# 136. Review mở trên các thay đổi của git, và comment được gửi tới agent

> Bản tiếng Anh: [0136-review-git-changes-and-send-comments.md](0136-review-git-changes-and-send-comments.md). Giữ hai bản đồng bộ trong cùng một commit.

- **Ngày:** 2026-12-13
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Review của Lotus Studio (ADR 0112) chỉ mở trên các file mà một session đã đổi, và
  comment viết trên các dòng của nó chỉ đi vào commit message. Một diff mở từ trang Git hoặc từ
  Changes ở panel phải, nơi người ta đọc thay đổi, không có cách nào để comment, và không comment nào
  tới được agent.

## Quyết định

**Review mở trên những gì git báo là đã đổi** (`ReviewMessage.OpenGit(path)`): mọi file trong
repository của thư mục đang mở mà git liệt kê, trừ file bị ignore và thư mục untracked, đặt tên
tương đối với thư mục, hiện tại `path`, cho session đang hiện. Thanh tiêu đề của hộp thoại diff có
Review…, nút này đóng hộp thoại và mở review tại đó; Changes ở panel phải có Review, tại file đầu
tiên. Các file vẫn còn thay đổi được hỏi như với review của một session; đọc, chọn, comment và
commit đều như cũ.

**Một comment biết nó nằm ở đâu.** Khi viết trên một vị trí của diff đang hiện, comment giữ vị trí
đó, đọc từ diff: số và nội dung của dòng mới (`line 205: var java = …`), số cũ và nội dung của dòng
bị xóa, hoặc các dòng của một hunk trong file mới (`Review.Comment.place`).

**Comment được gửi tới agent.** Bên cạnh "n comments go with the commit", Send Comments to Agent
đóng review, hiện session (của review, nếu không thì session đang hiện) bên cạnh code và đặt các
comment vào bản nháp của nó, mỗi comment kèm file, vị trí và nội dung (`ReviewPrompts.comments`),
để người dùng đọc rồi gửi.

## Hệ quả

- Review trên thay đổi của git liệt kê cả những file session không đụng tới; hỏi model viết review
  hay commit message vẫn chỉ đọc những file session đã đổi, như trước.
- Luật: `ReviewPromptsLawsTest` (bản nháp nêu file, vị trí và nội dung của từng comment; vị trí là
  dòng mới, dòng cũ với dòng bị xóa, hoặc các dòng của hunk), `StudioGitTest` (diff mở review, một
  comment trên dòng 2 tới được bản nháp của agent).
