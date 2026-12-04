# 24. Hover và nhấn

> Bản tiếng Anh cho agent: [0024-hover-and-press.md](0024-hover-and-press.md).

- **Ngày:** 2026-12-03
- **Trạng thái:** Đã chấp nhận

## Quyết định

màu xám của chính cửa sổ là `muted` của theme, cũng là `accent`, nên hover bằng accent không thấy được trên sidebar, các tab ở thanh tiêu đề và thanh trạng thái. Nay các control yên lặng lấy hover từ `Kit.hover()`, một lớp phủ màu chữ (5 đến 7% đen hoặc trắng) thấy được trên trang, trên thẻ và trên nền xám như nhau, `Kit.pressed()` đậm hơn một bậc, còn các control nổi (tab đang hiện, hàng hiện tại của sidebar, hàng được chọn của bộ chọn: `Kit.item(size, shown, ...)`, `sidebarItem(..., current, ...)`, `tab`) dùng `hoverShown()` và `pressedShown()` trên nền nghỉ màu viền. `Kit.quiet(box)` cho điều tương tự với thứ bấm được mà không phải nút (một mục của thanh trạng thái, số vấn đề). Một định luật trong kit (`HoverLawsTest`) giữ mỗi màu cách trạng thái nghỉ ít nhất 8 trên 255 trên trang, thẻ và nền xám, và một định luật trong Lotuspad (`HoverLawTest`) đi qua cây đã bố trí của editor có tab và thư mục, panel phải, các trang Git và Search, panel dự án của giao diện agent, thanh tìm, quick open, một menu, palette và Settings: mọi hộp có handler nhấn (trừ các tấm phủ cả cửa sổ) đều có style hover với màu khác trạng thái nghỉ thấy rõ trên nền bên dưới. Ảnh tệp và thư mục ở tab, cây thư mục và trang Git cùng một cỡ (`PadView.GLYPH`, 16, là một phân số nguyên của 64 điểm ảnh).
