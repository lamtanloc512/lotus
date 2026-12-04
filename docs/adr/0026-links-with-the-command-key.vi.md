# 26. Liên kết với phím lệnh

> Bản tiếng Anh cho agent: [0026-links-with-the-command-key.md](0026-links-with-the-command-key.md).

- **Ngày:** 2026-12-03
- **Trạng thái:** Đã chấp nhận

## Quyết định

giữ phím lệnh trên một ký tự chỉ hiện liên kết cho tên có định nghĩa. Lớp một, trong chương trình: `Languages.names` hỏi bộ lexer của chính ngôn ngữ (chạy với bảng loại token chứ không phải màu) và một từ là từ khoá, literal, chuỗi, chú thích hay markup thì không bao giờ là ứng viên, nên không hỏi server và không hiện bàn tay. Lớp hai: ứng viên được hỏi sau khi con trỏ nghỉ 120 ms (`Code.LINK_REST`, `Cmd.after`; `LinkDue`), bằng yêu cầu definition của server (`LinkProbed`), và chỉ được gạch chân khi câu trả lời có một chỗ; điều server đã nói được giữ theo văn bản của tài liệu (`Code.Answers`, có giới hạn, mọi chỉnh sửa đều quên đi; yêu cầu lỗi không phải là câu trả lời và sẽ hỏi lại), nên di chuyển qua các tên server đã trả lời thì hiện ngay. Command-click chỉ tới định nghĩa trên ứng viên. Định luật trong `NamesLawsTest` (từ khoá không bao giờ là tên, từ thường là tên, không gì trong chú thích hay chuỗi là tên) và trong `CodeTest` (từ khoá, chú thích, chuỗi, số và literal: không liên kết, không bàn tay, không yêu cầu; tên có định nghĩa: liên kết và bàn tay; tên không có, hoặc server lỗi: không; chỉnh sửa thì hỏi lại).
