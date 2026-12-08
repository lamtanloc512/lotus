# 90. Show Usages

> Bản đọc tiếng Việt của [0090-show-usages.md](0090-show-usages.md). Sửa bản này thì sửa bản kia trong cùng commit.

- **Ngày:** 2026-12-08
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Find References ([0038](0038-references.vi.md)) luôn mở một tab kết quả, chiếm một pane cho một câu hỏi thường chỉ cần liếc qua. Chủ dự án muốn một popup các chỗ dùng ngay tại con trỏ, như Show Usages của JetBrains.

## Quyết định

**Show Usages** (`code.usages`, ⌥⌘F7 trên macOS, Ctrl+Alt+F7 ở nơi khác; trong menu chuột phải của editor ngay dưới Find References và trong palette) hỏi server đúng câu `textDocument/references` như Find References và hiện câu trả lời thành **popup tại con trỏ**, dù nhiều hay ít. Đó là popup lựa chọn của [0038](0038-references.vi.md) ở chế độ thứ hai, không phải một loại popup mới: `References.Found` mang `References.Where` (`TAB`, `CHOICE` cho vài định nghĩa, `USAGES`) thay cho một cờ, và `References.Choice` mang `usages`, tài liệu nơi hỏi (`origin`) và số chỗ server đếm (`found`), nên các chỗ trong popup thành được tab kết quả mà không phải hỏi lại (`Choice.loaded`, `References.ChoiceTab`).

- **Đầu popup:** `Usages of EzyPacket (28)`: tên symbol bằng font code, số chỗ server đếm; khi danh sách bị cắt thì `Showing 100, 37 more`; một nút (`Open in Find Window ⌥⌘F7`) mở tab kết quả, phím tắt bấm lần nữa khi popup đang giữ bàn phím cũng vậy (một phím bắt của ô lọc).
- **Các dòng:** ô lọc giữ bàn phím (mọi từ nằm trong đường dẫn hoặc dòng code, như popup lựa chọn), rồi các chỗ nhóm theo file theo thứ tự của tab kết quả (`References.group`: file nơi hỏi trước, code trước test, rồi theo đường dẫn): mỗi file một dòng (icon, tên, thư mục mờ và cắt ở đầu, số chỗ), rồi mỗi chỗ một dòng (số dòng, dòng code bỏ thụt lề, chữ của symbol được tô màu info bằng font code). ↑ ↓ di chuyển (vòng lại), Enter hoặc click đi tới đó qua `Code.GoTo` (nên Go Back quay lại được), Escape đóng; dòng đang chọn được cuộn vào tầm nhìn.
- **Giới hạn:** vẽ tối đa `References.USAGES_MAX` (100) chỗ, sau bộ lọc; `References.bounded(rows, max)` cắt danh sách thành các đoạn liền nhau cùng một file và đếm phần còn lại. Một dòng được cắt tại chỗ dùng bởi `References.marked`: tối đa 48 ký tự phía trước, sau dấu ba chấm.

Luật trong `ReferencesLawsTest`: các nhóm sau khi giới hạn giữ đúng `min(n, max)` dòng đầu theo thứ tự, phần giữ và phần bỏ cộng lại là `n`; hai nhóm kề nhau khác file, và các dòng đã nhóm bằng `References.group` cho mỗi file một nhóm; popup usages vẽ không quá giới hạn và dòng đang chọn là một dòng được vẽ; ba phần của dòng được đánh dấu ghép lại là dòng đã bỏ khoảng trắng, phần giữa là chữ của span. Headless trong `UsagesTest` (popup chứ không phải tab; nhóm theo file, file hiện tại trước; mũi tên và Enter mở đúng chỗ, chọn sẵn; Escape; bấm phím lần nữa và nút đầu popup mở tab chỉ với một lần hỏi; hơn 100 chỗ thì hiện 100 và báo còn bao nhiêu; menu và palette). Ảnh từ `NavigationShots`.
