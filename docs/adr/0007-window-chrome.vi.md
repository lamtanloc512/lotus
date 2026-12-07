# 7. Khung cửa sổ

> Bản tiếng Anh cho agent: [0007-window-chrome.md](0007-window-chrome.md).

- **Ngày:** 2026-12-02
- **Trạng thái:** Đã chấp nhận

## Quyết định

icon là dữ liệu vector (`lotus.api.Icon`, hiển thị bằng `Node.Graphic`; bộ Lucide trong `lotus.kit.Icons`). Chương trình có thể tự vẽ thanh tiêu đề (`WindowOptions.titlebar(DRAWN)`, `Box.dragWindow()`); menu bar của macOS là dữ liệu (`lotus.api.Menu`, mỗi mục bấm một phím tắt), được cài khi app khởi động xong (lúc JWM thay menu bar bằng cái của nó), và cài lại mỗi khi một cửa sổ nhận focus mà menu bar không còn là của ta (`MacApp.keepMenus`, `ensureMenus`; nội dung menu bar là `MenuBar` thuần). Các lời gọi AppKit mà JWM thiếu đi qua Foreign Function API trong `lotus.desktop` (`Objc`, `MacApp`), chỉ trên main thread.

Thanh tự vẽ chỉ thay thanh của hệ thống trên macOS; trên Windows và Linux thanh tiêu đề của hệ thống vẫn nằm phía trên và kéo được cửa sổ, còn `dragWindow()` ở đó không làm gì (`MacApp.titlebarPress` trả về ngay khi không phải macOS). Khung mà một cửa sổ mới nhận là hàm thuần `WindowFrame.of(platform, titlebar)`: trên Windows host cho mọi cửa sổ khung đầy đủ của hệ thống (`setTitlebarVisible(true)`, trước khi đặt kích thước nội dung, để khung được tính vào kích thước cửa sổ), vì JWM 0.4.25 tạo cửa sổ Win32 với style đọc từ một handle chưa tồn tại (`WindowWin32::_createInternal`), nên thiếu menu hệ thống, viền kéo giãn và các nút thu nhỏ, phóng to, đóng. Thư viện Windows của JWM giữ nguyên ([ADR 0069](0069-our-own-jwm.vi.md)); cửa sổ trên Linux được window manager trang trí và cho kéo giãn như lúc tạo.
