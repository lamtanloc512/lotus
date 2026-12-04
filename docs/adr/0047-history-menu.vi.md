# 47. Menu History

> Bản tiếng Anh cho agent: [0047-history-menu.md](0047-history-menu.md).

- **Ngày:** 2026-12-04
- **Trạng thái:** Đã chấp nhận

## Quyết định

các phiên trước được nhóm theo ngày (`SessionList.days`: Today, Yesterday, thứ trong tuần, ngày tháng), mới nhất trước, mỗi phiên có tiêu đề, thư mục dự án, cách đây bao lâu và đã đổi bao nhiêu tệp; các phiên đang mở vẫn ở đầu; tệp không đọc được là một hàng nhẹ "Session from 3 Dec, 10:31 — cannot be read" (giờ lấy từ tên tệp, `SessionList.stamp`, không bao giờ để lời của bộ phân tích cú pháp làm tiêu đề) có dòng chi tiết là lý do và bấm vào thì hiện tệp trong Finder (`SessionStore.Entry.path`); menu rộng 340 px và cuộn bên trong cửa sổ khi dài (`Menus.fitted`); mở nó thì liệt kê lại những gì đã lưu cùng đồng hồ (`Harness.Stored`), nên thời gian tương đối đếm từ lúc đó và các phiên của chính lần chạy này được biết qua tệp của chúng (`Library.kept`). Luật trong `SessionListLawsTest`.
