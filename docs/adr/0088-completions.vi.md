# 88. Gợi ý hoàn thành (completion)

> Bản đọc tiếng Việt của [0088-completions.md](0088-completions.md). Sửa bản này thì sửa bản kia trong cùng commit.

- **Ngày:** 2026-12-07
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Danh sách gợi ý chỉ hiện nhãn của server, một dòng chi tiết, và chèn một đoạn chữ phẳng. Những gì
  giao thức cho thêm đều bị bỏ: các sửa đổi đi kèm một mục (một dòng import ở đầu file), chi tiết và tài liệu mà server
  chỉ điền khi được hỏi (`completionItem/resolve`), các điểm dừng Tab của snippet và lệnh của mục. Đo với các server
  thật ngày 2026-12-07: mục của TypeScript, Python và C đến mà không có chi tiết, và một class Java chọn từ danh sách
  không bao giờ được import.

## Quyết định

- **Các sửa đổi đi kèm một mục.** `Lsp.Completion.also` giữ `additionalTextEdits` của mục, theo vị trí trong đoạn chữ
  lúc server được hỏi. `Lsp.accept` thay chữ đang gõ và làm các sửa đổi đó trong một lượt (`Lsp.apply`); sửa đổi nào
  chồng lên chữ đang gõ thì bị bỏ, và con trỏ đứng ngay sau chữ vừa chèn, dịch theo phần mà các sửa đổi phía trước đã
  thêm hoặc bớt. Luật trong `LspLawsTest` (`acceptingIsTheWordAndItsEditsInOneBatch`, `anEditOverTheWordIsLeftOut`).
