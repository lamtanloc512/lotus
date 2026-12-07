# 17. Bàn phím

> Bản tiếng Anh cho agent: [0017-keyboard.md](0017-keyboard.md).

- **Ngày:** 2026-12-02
- **Trạng thái:** Đã chấp nhận

## Quyết định

phím tắt là dữ liệu gắn trên box (`onKey("mod-s", msg)`, đi lên từ node đang focus), focus là một `NodeId` do runtime giữ, ô nhập là controlled và runtime giữ con trỏ soạn thảo, vùng chọn và chuỗi đang gõ của bộ gõ. Ưu tiên quy ước macOS (`mod` = Command, phím soạn thảo ⌥/⌘).

Tài liệu của một editor (2026-12-07): một editor, dưới một khoá, có thể lần lượt hiện nhiều tài liệu, như ô soạn tin của Lotuspad hiện bản nháp của từng phiên. Chương trình đặt tên tài liệu bằng `Editor.document(id)` (giữ trong `Node.Editor.Assist.document`), và runtime giữ tên ấy trong lịch sử undo của editor (`History.document`). Khi tên đổi (tên được so bằng `equals`), runtime cho editor bắt đầu lại trên chữ mới (`Interaction.Area.opened`): lịch sử undo trống, không có phần đang gõ bằng IME, caret ở cuối và được cuộn vào tầm nhìn, không giữ cột cho ↑ và ↓. Runtime chỉ giữ tên cuối cùng, nên hiện A, rồi B, rồi lại A thì B bắt đầu lại từ đầu, rồi A cũng bắt đầu lại từ đầu: lịch sử của A từ trước khi hiện B không còn. Tiêu điểm vẫn ở editor, vì node vẫn là node cũ, nên một lần chuyển không bao giờ dời bàn phím: trước đây một editor có khoá theo từng tài liệu xuất hiện như mới và giành bàn phím bằng autofocus, hoặc để mất nó vào code. Một editor không đặt tên tài liệu thì là một tài liệu, như trước. Luật trong `EditorDocumentTest.undoNeverCrossesIntoAnotherDocument` (gõ gì trong một tài liệu thì undo trong tài liệu kia cũng không bao giờ mang lại, và tài liệu đầu vẫn như cũ), cùng các ví dụ cho tiêu điểm, phần đang gõ bằng IME và caret, và cho một tài liệu hiện lại vẫn giữ lịch sử của nó.
