# 25. Nút

> Bản tiếng Anh cho agent: [0025-buttons.md](0025-buttons.md).

- **Ngày:** 2026-12-03
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Theo Settings của Claude

## Quyết định

mọi nút đều phẳng, không sheen, không viền, không bóng, phân biệt bằng màu nền. `PRIMARY` là màu đặc và là hành động khẳng định duy nhất của một màn hình (Send, Approve, Save); `SECONDARY` là tonal, một lớp phủ màu chữ (`Kit.tonal()`, 6% đen hoặc 10% trắng, `tonalHover()` và `tonalPressed()` mỗi cái đậm thêm một bậc), cho các hành động đứng riêng (Open, Sign in, Load models, Stage); `OUTLINE` là viền mảnh trên nền trong suốt, cho thanh công cụ; `GHOST` cho Cancel, Discard, Close, nút icon và hành động nằm trong hàng. Ô nhập có viền mảnh và không có bóng. Hàng của Settings gồm tiêu đề và một dòng giải thích, control ở bên phải, cách nhau bằng khoảng trống, không kẻ đường giữa; các trường của model được lưu cùng nhau từ một thanh cố định dưới trang, chỉ hiện "Unsaved changes" cùng Discard và Save khi chúng khác với bản đã lưu (`Settings.Open.changed()`). Định luật: `ButtonLawsTest` (phẳng, nền tonal thấy được khi nghỉ trên trang, trên thẻ và trên nền xám, hover và nhấn là các bậc thấy rõ, nhãn có độ tương phản 4.5:1 trên nền của nó) và `SettingsTest.onlyAnEditLeavesSomethingToSave`.
