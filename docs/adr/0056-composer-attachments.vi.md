# 56. File đính kèm trong khung soạn tin

> Bản tiếng Anh cho agent: [0056-composer-attachments.md](0056-composer-attachments.md).

- **Ngày:** 2026-12-04
- **Trạng thái:** Đã chấp nhận

## Quyết định

các mention `@file` trong draft được vẽ thành chip phía trên chữ của khung soạn tin (`HarnessView.attached`): hình thì
hiện thumbnail của chính nó, file khác hiện glyph và tên, mention có dòng thì đọc là `A.java:3-4`. Khi chip hiện
thumbnail, khung soạn tin ẩn đường dẫn ảnh khỏi ô nhập và giữ đường dẫn trong yêu cầu gửi cho agent. Việc sửa nội
dung tin nhắn vẫn giữ ảnh đính kèm. Nhấn chip thì mở file (`Harness.OpenFile`: panel ở Agent view, tab ở
editor); nút X bỏ mention, cùng dấu cách nó thêm, ra khỏi draft (`Mentions.without`). Mention được đọc thuần
(`Mentions.of`: `@` đứng đầu draft hoặc sau một khoảng trắng, đường dẫn trần tới khoảng trắng đầu tiên hoặc có ngoặc
kép, `:12-20` hay `#L12` cho các dòng, không bao giờ chồng nhau), và chip chỉ vẽ cho mention trỏ tới file có thật. Hình
được đọc qua một `Memo` khoá theo file (`HarnessView.PICTURES`), vì khung soạn tin được vẽ mỗi frame và hình đã dán
không đổi dưới nó; cùng một instance `Image` tới view, đó là thứ cho renderer giải mã nó một lần. Luật và ví dụ:
`MentionsTest` (mention theo thứ tự và không chồng nhau; thứ mà phím dán ghi ra đọc lại đúng; bỏ một cái thì tìm thấy
những cái còn lại đúng chỗ) và `ComposerAttachmentsTest` (hình đã dán hiện thumbnail, file hiện tên, bỏ mention thì mất
chip).
