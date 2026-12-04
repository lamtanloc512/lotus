# 3. Design system

> Bản tiếng Anh cho agent: [0003-design-system.md](0003-design-system.md).

- **Ngày:** 2026-12-02
- **Trạng thái:** Đã chấp nhận

## Quyết định

giao diện của bộ component Auvyx trong `auvyx-kits` (nay là Lotus Light và Lotus Dark; mặc định của Lotuspad là Modern của VS Code, xem mục Looks bên dưới), nằm ở `lotus.kit`. View chỉ dùng token và component của nó. Font thuộc về theme: mặc định là font của nền tảng (`Fonts.platform()`; code dùng font monospace của từng nền tảng: SF Mono, Cascadia Mono hoặc Consolas, `monospace` của desktop), font Auvyx đóng gói khi được chọn (`Fonts.auvyx()`). Tên font có thể là một danh sách kiểu CSS (`"Cascadia Mono, Consolas, Courier New"`), nên code không bao giờ rơi về font không đều. Chữ đặt trên baseline half-leading kiểu CSS, nên căn giữa như trong trình duyệt.
