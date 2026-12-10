# 112. Review thay đổi của một session: session nêu tên file, HEAD đối chiếu đĩa để vẽ

> Bản tiếng Anh: [0112-studio-session-review.md](0112-studio-session-review.md). Giữ cả hai khớp nhau trong cùng một commit.

- **Ngày:** 2026-12-10
- **Trạng thái:** Đề xuất (bước 17 trong roadmap của ADR 0110, phần đầu đã làm)
- **Bối cảnh:** Agent sửa file trong thư mục đang mở, và người dùng phải đọc lại những gì nó làm rồi
  commit. Lotuspad giữ việc đó trong `Review`, một class 1.739 dòng vừa gọi git, vừa gọi model, vừa
  vẽ, từ một chỗ. Các tầng của Lotus Studio (ADR 0110) tách những thứ đó ra, và session của agent đã
  là một value (ADR 0111). Còn thiếu là ba câu trả lời của review lấy từ đâu: session đã đổi những
  file nào, thay đổi của một file trông ra sao, và một commit gồm những gì.

  `infrastructure.agent.AgentPort` chỉ báo một lượt chạy, không có danh sách file. Session thì có:
  engine báo mọi file nó ghi thành `AgentEvent.FileChanged`, và `Session.apply` giữ chúng trong
  `Session.changes`, mỗi file kèm text trước khi session chạm lần đầu và text hiện tại.

## Quyết định

**Session nêu tên file; git và đĩa vẽ chúng; git commit chúng.** Mỗi việc là một request do một
performer làm, nên panel không bao giờ tự I/O (ADR 0110).

- **Danh sách là `changes` của session.** `ReviewMessage.Open(session)` lấy các đường dẫn session đã
  ghi, theo thứ tự nó đổi lần đầu, rồi hỏi `ReviewRequest.ListChanged(folder, paths)` những file
  `git status` còn liệt kê. File session đã trả lại như cũ, hoặc file đã commit, thì rơi ra; ngoài
  repository thì các đường dẫn trả về nguyên như cũ và panel vẫn hiện chúng.
- **Diff của một file là text của nó trong HEAD đối chiếu file trên đĩa**, dựng bằng `LineDiff` và
  `Patch.of`. Không dùng `git diff`: nó bỏ qua file session tạo ra (không có text trong index) hoặc
  xoá đi (không còn file), mà đó là hai trường hợp agent tạo ra nhiều nhất. File mà hai bên cộng lại
  quá 20.000 dòng thì báo như vậy thay vì diff, để một file sinh tự động không giữ chặt panel.
- **Commit stage các đường dẫn được chọn rồi commit index** (`git add` rồi `git commit`), trả về
  object id của commit, đóng panel, nói commit đó trong notice và hỏi lại status của thư mục. Nó ghi
  cả index, như git vẫn làm, nên thứ gì đã stage sẵn sẽ đi cùng các file này; panel nói rõ điều đó.
- **Comment được giữ trên một hunk hoặc một dòng và đi cùng commit.** Chọn một dòng thì mở một ô
  ngay đó: chữ gõ vào là một `Review.Comment` (`path`, `spot`, `text`), mỗi chỗ một cái, xoá hết chữ
  là bỏ đi. Commit rồi nói message và, dưới `Reviewed:`, từng comment dạng `path:hunk.line — text`,
  nên bản review tới được lịch sử mà không phải giữ thêm một kho thứ hai cho khớp.
- **Panel là một value.** `domain.review.Review` giữ danh sách file, file đang hiện, patch của nó,
  hunk hoặc dòng được chọn, các comment, các file được chọn để commit, message và lỗi; luật của nó ở
  `ReviewLawsTest`. `Studio.review` là `Optional<Review>`, đúng dạng một dialog ở đó, và được
  `ui.review.ReviewView` vẽ thành danh sách file bên cạnh diff với hàng commit ở dưới. Title bar và
  panel của agent mỗi nơi có nút mở nó.

## Hệ quả

- File do một lệnh shell đổi thì không có trong danh sách: engine báo những sửa đổi nó làm qua công
  cụ của nó, không phải mọi byte trên đĩa. Diff vẫn cho thấy đúng đĩa với những file có trong danh
  sách.
- Việc chép vẫn trung thực: review của một session là một value, diff chỉ đọc khi được hỏi, và một
  frame chỉ dựng lại các dòng trong tầm nhìn.
- Bản review cả session do agent viết còn lại; xem `docs/studio/roadmap.md`.
- Một comment là một dòng: viết trong một ô, không phải editor Markdown, và không sửa được sau khi
  commit đã mang nó đi.
