# 16. Cuộn

> Bản tiếng Anh cho agent: [0016-scrolling.md](0016-scrolling.md).

- **Ngày:** 2026-12-02
- **Trạng thái:** Đã chấp nhận

## Quyết định

`scrollY(START | END)` trên một cột; độ cuộn là state của runtime trong `Interaction` (theo `NodeId`), áp dụng sau layout và trước hit-test và paint, `view` không bao giờ thấy. `END` bám theo nội dung mới khi người dùng đang ở cuối.
