# 15. Cửa sổ

> Bản tiếng Anh cho agent: [0015-windows.md](0015-windows.md).

- **Ngày:** 2026-12-02
- **Trạng thái:** Đã chấp nhận

## Quyết định

JWM (JetBrains Window Management) lo cửa sổ và input, backend GPU của Skia lo vẽ, nằm trong `lotus.desktop`. Host headless và host có cửa sổ chạy cùng một `Loop` và state machine `Interaction`.
