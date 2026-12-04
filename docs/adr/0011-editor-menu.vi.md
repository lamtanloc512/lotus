# 11. Menu của editor

> Bản tiếng Anh cho agent: [0011-editor-menu.md](0011-editor-menu.md).

- **Ngày:** 2026-12-02
- **Trạng thái:** Đã chấp nhận

## Quyết định

menu chuột phải trên văn bản (`Menus.text`) có bốn nhóm của Zed theo thứ tự của Zed (tới định nghĩa, khai báo, định nghĩa kiểu, triển khai, tham chiếu, lời gọi tới và đi; đổi tên, định dạng, định dạng vùng chọn, quick fix, thêm vào luồng agent; cắt, chép, chép và cắt gọn, dán; hiện trong Finder, mở terminal, chép permalink, lịch sử file), các mục riêng của Lotuspad (bộ chọn ký hiệu, quay lại, đi tiếp, lỗi, chọn tất cả, tìm) nằm trong nhóm của chúng. Mục chưa chạy được vẫn ở đó, bị làm mờ: file không có server (`Menus.Text.served`, hỏi lúc menu mở vì view không hỏi được), chưa chọn gì, không có repository hoặc remote (từ `Changes.Repo`, nay giữ remote `origin` cạnh status). Phím của mỗi dòng đến từ `PadCommands.keyLabel`, viết theo nền tảng từ bảng phím (phím của lệnh `Press` trên nền tảng đó, nếu không thì phím gán đầu tiên), không bao giờ gõ tay vào menu. Dòng của một lệnh hiện phím một nhịp đầu tiên, nếu không thì chuỗi đầu tiên viết như Zed (`⌘K ⌘H`); các phím là phím của Zed (xem Phím bên dưới). Editor đang focus nhận Option-chữ làm văn bản, nên các phím Option-chữ của bảng phím được trao cho editor làm capture (`Code.optionLetters`). `Position` của `Pad.Caret` mang neo của vùng chọn (`start()`, `end()`, `backwards()`): vùng chọn kéo ngược có con trỏ ở đầu, điều mà `index - selected` từng tính sai. Tham chiếu tới các dòng là `@path:12-20` trong ô soạn (`Harness.mention`). Lời gọi và tham chiếu mở một tab kết quả (xem Tham chiếu, 2026-12-04); commit của một file là thứ duy nhất thanh tham chiếu (`Code.Listing`: `Nothing` hoặc `Commits`) còn liệt kê; diff của commit mở trong dialog diff của agent (`Harness.CommitView`). Copy and Trim (`CopyTrim`), các dòng đang chọn (`SelectedLines`) và permalink (`lotus.git.Permalink`) là hàm thuần có property test.
