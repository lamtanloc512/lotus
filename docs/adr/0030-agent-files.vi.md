# 30. Agent files

> Bản tiếng Anh cho agent: [0030-agent-files.md](0030-agent-files.md).

- **Ngày:** 2026-12-03
- **Trạng thái:** Đã chấp nhận

## Quyết định

bảng bên phải của chế độ Agent là nơi duy nhất cho các thay đổi của phiên (thanh bên chỉ còn Projects; khi bảng đóng, nút bảng trên thanh tiêu đề mang số thay đổi). Ba phần của nó (thông tin phiên, kế hoạch và lệnh; thanh chia; Changes) mỗi phần là một hộp có giới hạn, tự cuộn và tự cắt nội dung trên màu của thẻ, nên phần này không bao giờ vẽ xuyên qua phần kia (`AgentPanelTest`). Tệp agent tạo ra mở được từ mọi nơi: các chip cuối lượt lấy từ `Session.Checkpoint` của chính lượt đó (nên tệp do một lệnh hay bản vá nhiều tệp của Codex tạo ra cũng có chip, và đường dẫn model viết là `./a`, `a//b` hay đầy đủ vẫn tìm ra thay đổi của nó qua `AgentFiles.changed`), tệp do lệnh tạo mà không có văn bản để so (ảnh, tệp rỗng) được ghi chú của lệnh nêu tên (`FolderSnapshot.Changes.NOTE`, đọc lại bằng `named`) và mở trong tab của trình soạn thảo, Open file và Open in Editor tính theo thư mục của chính phiên (không phải thư mục cửa sổ đang hiện), còn bảng thư mục và quick open liệt kê tệp mới ngay khi một công cụ hay một lượt kết thúc (`AgentFiles.refresh`, không chờ bộ theo dõi). Luật: `AgentFilesLawsTest`, `FolderSnapshotTest.aNotesNamesReadBack`; mỗi đường vào là `AgentFilesTest`. Trong chế độ Agent, các đường vào này hiện tệp ở trình xem của bảng (xem Agent file viewer bên dưới); "mở trong một tab trình soạn thảo" là việc của chế độ Editor.

Changes lấy từ git (2026-12-05): danh sách Changes ở panel phải là những gì git báo đã thay đổi trong thư mục session đang làm việc (`GitPanel.changed`: xung đột trước, rồi file có phần chưa stage, rồi file chỉ có phần đã stage), trùng với trang Git, chứ không còn là các file agent của session đã sửa, vốn dồn lại tới khi từng file được review kể cả khi việc đã được commit. Mỗi dòng hiện chữ thay đổi của file theo màu của nó và mở review tại file đó, đúng phía của nó (`GitPanel.ReviewAt`); nút Review mở review cho cả danh sách; số trên thanh tiêu đề đếm theo danh sách này. Ngoài repo git, section ghi rõ điều đó. Các chỉnh sửa riêng của session vẫn được giữ cho review của session. Test: `AgentPanelTest.theListIsWhatGitSaysIsChanged`, `aRowOfTheRightPanelOpensTheReviewAtIt`.
