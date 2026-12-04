# 30. Agent files

> Bản tiếng Anh cho agent: [0030-agent-files.md](0030-agent-files.md).

- **Ngày:** 2026-12-03
- **Trạng thái:** Đã chấp nhận

## Quyết định

bảng bên phải của chế độ Agent là nơi duy nhất cho các thay đổi của phiên (thanh bên chỉ còn Projects; khi bảng đóng, nút bảng trên thanh tiêu đề mang số thay đổi). Ba phần của nó (thông tin phiên, kế hoạch và lệnh; thanh chia; Changes) mỗi phần là một hộp có giới hạn, tự cuộn và tự cắt nội dung trên màu của thẻ, nên phần này không bao giờ vẽ xuyên qua phần kia (`AgentPanelTest`). Tệp agent tạo ra mở được từ mọi nơi: các chip cuối lượt lấy từ `Session.Checkpoint` của chính lượt đó (nên tệp do một lệnh hay bản vá nhiều tệp của Codex tạo ra cũng có chip, và đường dẫn model viết là `./a`, `a//b` hay đầy đủ vẫn tìm ra thay đổi của nó qua `AgentFiles.changed`), tệp do lệnh tạo mà không có văn bản để so (ảnh, tệp rỗng) được ghi chú của lệnh nêu tên (`FolderSnapshot.Changes.NOTE`, đọc lại bằng `named`) và mở trong tab của trình soạn thảo, Open file và Open in Editor tính theo thư mục của chính phiên (không phải thư mục cửa sổ đang hiện), còn bảng thư mục và quick open liệt kê tệp mới ngay khi một công cụ hay một lượt kết thúc (`AgentFiles.refresh`, không chờ bộ theo dõi). Luật: `AgentFilesLawsTest`, `FolderSnapshotTest.aNotesNamesReadBack`; mỗi đường vào là `AgentFilesTest`. Trong chế độ Agent, các đường vào này hiện tệp ở trình xem của bảng (xem Agent file viewer bên dưới); "mở trong một tab trình soạn thảo" là việc của chế độ Editor.
