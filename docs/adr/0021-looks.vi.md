# 21. Looks

> Bản tiếng Anh cho agent: [0021-looks.md](0021-looks.md).

- **Ngày:** 2026-12-03
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Xem [`vscode-themes.vi.md`](../research/vscode-themes.vi.md)

## Quyết định

giao diện mặc định là của chính VS Code, Light Modern và Dark Modern, vì giao diện zinc của Auvyx khó đọc; Auvyx vẫn còn là Lotus Light và Lotus Dark. `lotus.kit.Look` là một `Theme` kèm `SyntaxTheme` của nó; `Look.bundled()` liệt kê Light Modern, Dark Modern, Light+, Dark+, Lotus Light, Lotus Dark. Các file `extensions/theme-defaults/themes/*.json` của VS Code được đóng gói nguyên bản (MIT, `lotus-kit/NOTICE`) và được `VsTheme.parse` thuần đọc (JSON có chú thích, chuỗi `include`, file `tokenColors`); `VsTheme.theme()` ánh xạ `colors` lên các token bằng một hàm toàn phần (khóa nào theme thiếu thì lấy từ mặc định của VS Code cho nền sáng hoặc tối, `VsDefaults`; chữ success, warning, error, info và chữ phụ được dịch về phía màu chữ vừa đủ để giữ 4,5:1, `Colors.readable`). Năm token được thêm cho những gì kit từng vẽ bằng màu chọn tay: `selected` và `selectedForeground` (tab, hàng hoặc trang hiện tại, trước đây là `border`), `fieldBackground` và `fieldBorder`, `statusBar`; `hoverShown` và `pressedShown` là lớp phủ hover và nhấn chồng lên `selected`, nên điều khiển nổi vẫn đổi bước ở mọi look. `Prefs.theme` là một `ThemeChoice` (`Auto`: Modern theo giao diện; `Bundled(id)`; `Imported(file)`, luật khứ hồi); Settings > Appearance liệt kê các look và có "Import VS Code theme…", một file được `Themes.read` đọc từ một lệnh (include của nó chỉ từ thư mục của chính nó), giữ trong `Pad.Model.imported` và đọc lại lúc khởi động (`Settings.loadTheme`); chọn một look sẽ bỏ file cú pháp ⌘K ⌘T, và `Pad.Model.colours(theme)` là màu dùng để tô code. Các luật trên mọi look đóng gói sẵn: cặp chữ giữ 4,5:1, ánh xạ toàn phần, luật hover và nút, mọi điều khiển bấm được đều có hover (`HoverLawTest`), và view không gọi tên màu nào (`NoColourLiteralsTest`). Vòng focus và màu vùng chọn của máy chủ lấy từ look lưu lần trước và giữ nguyên khi chọn look khác; minimap, thanh cuộn và dòng hiện tại chưa theme hóa.
