# 20. Lệnh

> Bản tiếng Anh cho agent: [0020-commands.md](0020-commands.md).

- **Ngày:** 2026-12-02
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Xem [`command-registry.vi.md`](../research/command-registry.vi.md)

## Quyết định

một lệnh là dữ liệu (`Command`: id, tiêu đề, nhóm, và hoặc một hàm từ state ra `Optional<Msg>`, hoặc một phím tắt mà ô text đang focus tự xử lý); phím là một `Keymap` riêng gồm các luật theo context, key map của người dùng chồng lên (`defaults.then(user)`; task 2.5: `~/.lotuspad/keymap`, các section `[context]` gồm những dòng `keys = command`, `= -` để bỏ gán, do `UserKeys` đọc thuần (luật: parse của render là chính key map đó), giữ trong model và áp dụng lại khi file được lưu; Open Key Map trong palette và trong Settings, trang Editor của Settings liệt kê các lỗi do luật của người dùng gây ra; menu bar gốc nhận chúng ở lần mở sau); một `CommandRegistry` cho ra binding `onKey`, thanh menu và palette, còn `problems` kiểm tra tham chiếu và xung đột phím trên mọi nền tảng. Palette (⇧⌘P, Ctrl+Shift+P; `Palette`, một lớp phủ lên cả hai view) liệt kê các lệnh `Send` có message trong state, không bao giờ chính nó, kèm phím viết theo cách của nền tảng, và khi ô rỗng thì các lệnh vừa chạy đứng trước (giữ trong model); lệnh `Press` bị bỏ cho tới khi chương trình bấm được phím cho ô đang focus (xem các câu hỏi mở); chuỗi phím viết như Zed (`⌘K ⌘S`). Ô nhập và cửa sổ các dòng của nó là `Picking`, dùng chung với các picker ký hiệu. Nằm trong `lotus.pad` cho tới khi có chương trình thứ hai cần đến.
