# 4. Control

> Bản tiếng Anh cho agent: [0004-controls.md](0004-controls.md).

- **Ngày:** 2026-12-02
- **Trạng thái:** Đã chấp nhận

## Quyết định

một hình dạng cho mọi control, của tab file: viên thuốc bo tròn, lặng lẽ. `Kit.Size` (XS, SM, DEFAULT, LG) gọi tên một hàng của `Metrics` (chiều cao, bo góc, đệm hai bên, khoảng cách icon, cỡ icon, cỡ chữ), suy ra từ khoảng cách, bo góc và thang chữ của theme rồi nhân với tỉ lệ chữ của nó (`uiSize` của Prefs), nên cỡ chữ của workbench là nút chỉnh duy nhất. SM là tab (7 đơn vị, chữ 13 px, bo md), DEFAULT là 8 đơn vị; hàng menu cũng là SM (`Kit.MENU_SIZE`), nên chữ trong menu bằng chữ trên thanh tab. Nút mọi biến thể, `iconButton`, `segment`, `tab`, `item` (hàng hoặc chip bấm được, lặng lẽ), hàng menu, `toggle` và ô nhập (`input(..., size)`, cùng `framed` và `lineEditor` cho editor một dòng cần captures hoặc yêu cầu chọn) đều đọc bảng này; view chọn một cỡ và không tự viết bo góc hay chiều cao control. Một luật jqwik trong kit (`MetricsLawsTest`) và một luật đã bố cục trong Lotuspad (`ControlsLawTest`) giữ cho nút, nút icon, segment và ô nhập cùng cỡ cao bằng nhau, cùng bo góc và cùng đường chữ.
