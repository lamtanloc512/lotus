# 50. Thanh hoạt động

> Bản tiếng Anh cho agent: [0050-activity-bar.md](0050-activity-bar.md).

- **Ngày:** 2026-12-04
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Như activity bar của VS Code; thay cho bộ chuyển ở đầu sidebar và các nút trang của màn hình Editor trên thanh trạng thái

## Quyết định

màn hình Editor có một cột icon trang ở mép trái cửa sổ (`ActivityBar`, chỉ là view, rộng 44 px), mỗi trang của sidebar một icon, từ trên xuống: Files, Git, Search, Outline (`ActivityBar.ITEMS`). Nó vẫn ở đó khi sidebar đóng. Mỗi nút là một `Kit.item` 34 px với icon 20 px, `selected` khi trang của nó đang hiện; nhấn sẽ gửi `StatusBar.Page`: trang đang hiện thì đóng sidebar, trang khác thì mở sidebar ở trang đó. Icon Git mang một huy hiệu số file mà trang Git liệt kê (bỏ file bị ignore, trên 99 là `99+`) trên nền `primary`. Sidebar là một panel riêng ở cả hai màn hình, vẽ như nội dung và panel bên phải: trên `background`, bo góc `radiusXl`, có viền và `shadowXs` (`PadView.card`); ở màn hình Agent một lề `space(2)` giữ nó cách mép cửa sổ, và splitter được báo khoảng trống bên trái sidebar (`Pad.ResizeSidebar.lead`). Từ nay mọi trang thêm vào sidebar đều có icon ở đây, không có bộ chuyển trong sidebar; đầu sidebar là của chính trang đó (tên thư mục, `Search`, các tab của trang Git). Màn hình Agent không có thanh hoạt động: sidebar của nó có một trang, Projects, bật tắt từ thanh trạng thái (xem [Thanh trạng thái](0048-status-bar.vi.md)). Settings vẫn ở bánh răng trên thanh tiêu đề. Splitter của sidebar đo bề rộng từ mép phải của thanh (`Pad.ResizeSidebar`). Vì nội dung giữ key của nó khi sidebar mở và đóng, runtime nay báo lại caret của editor đang focus khi layout dời nó (`Interaction.Area.told`), nên popup ở caret mở đúng chỗ caret. Luật: `StatusBarItemsTest` (thanh hiện trang đang hiện; nhấn thì chuyển hoặc đóng), `HoverLawTest` (mọi nút có hover trong mọi look có sẵn), `PanelWidthLawsTest` (splitter theo con trỏ từng pixel một), `AssistTest` (caret bị layout dời được báo lại, một lần; khung hình không dời gì thì không báo gì).
