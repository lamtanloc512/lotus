# 7. Khung cửa sổ

> Bản tiếng Anh cho agent: [0007-window-chrome.md](0007-window-chrome.md).

- **Ngày:** 2026-12-02
- **Trạng thái:** Đã chấp nhận

## Quyết định

icon là dữ liệu vector (`lotus.api.Icon`, hiển thị bằng `Node.Graphic`; bộ Lucide trong `lotus.kit.Icons`). Chương trình có thể tự vẽ thanh tiêu đề (`WindowOptions.titlebar(DRAWN)`, `Box.dragWindow()`); menu bar của macOS là dữ liệu (`lotus.api.Menu`, mỗi mục bấm một phím tắt), được cài khi app khởi động xong (lúc JWM thay menu bar bằng cái của nó), và cài lại mỗi khi một cửa sổ nhận focus mà menu bar không còn là của ta (`MacApp.keepMenus`, `ensureMenus`; nội dung menu bar là `MenuBar` thuần). Các lời gọi AppKit mà JWM thiếu đi qua Foreign Function API trong `lotus.desktop` (`Objc`, `MacApp`), chỉ trên main thread.
