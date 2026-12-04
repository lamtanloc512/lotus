# 1. Mô hình runtime

> Bản tiếng Anh cho agent: [0001-runtime-model.md](0001-runtime-model.md).

- **Ngày:** 2026-12-02
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Xem [`runtime-model.vi.md`](../research/runtime-model.vi.md)

## Quyết định

- Hỗ trợ cả hai kiểu handler: hàm `S -> S` (`Program.simple`) và `Msg` + `update` (`Program.of`).
- Layout: tự viết tập con flexbox bằng Java thuần, nằm trong `lotus.core`.
- Renderer: dùng Skia qua Skija trước, đặt sau interface `lotus.render`.
