# 17. Bàn phím

> Bản tiếng Anh cho agent: [0017-keyboard.md](0017-keyboard.md).

- **Ngày:** 2026-12-02
- **Trạng thái:** Đã chấp nhận

## Quyết định

phím tắt là dữ liệu gắn trên box (`onKey("mod-s", msg)`, đi lên từ node đang focus), focus là một `NodeId` do runtime giữ, ô nhập là controlled và runtime giữ con trỏ soạn thảo, vùng chọn và chuỗi đang gõ của bộ gõ. Ưu tiên quy ước macOS (`mod` = Command, phím soạn thảo ⌥/⌘).
