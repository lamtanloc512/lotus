# 27. Độ rộng các panel

> Bản tiếng Anh cho agent: [0027-panel-widths.md](0027-panel-widths.md).

- **Ngày:** 2026-12-03
- **Trạng thái:** Đã chấp nhận

## Quyết định

cửa sổ nhường trước văn bản. Panel nội dung giữ cơ sở của nó (`PadView.CONTENT_BASIS`, 360) và không bao giờ trả lại; sidebar và panel phải có độ rộng cố định cùng `Style.shrinkTo(sàn)` (`Prefs.SIDEBAR_MIN` 140, `Prefs.PANEL_MIN` 200), nên một hàng tràn sẽ lấy độ rộng từ chúng, theo tỷ lệ, xuống tới sàn, còn độ rộng cố định không có nó thì không bao giờ co (một định luật trong `LayoutShrinkToTest`). Kéo không xin nhiều hơn cửa sổ còn lại: `Prefs.most(max, min, row, others)` từ hộp cha của thanh chia (`Drag.within`), `PANEL_MAX` 1400 và `SIDEBAR_MAX` 520 khi cửa sổ rộng. Panel phải của giao diện editor từng có `grow(1)` và chia chỗ trống với nội dung, nên thanh chia theo con trỏ với nửa tốc độ; nay cả hai panel đúng bằng độ rộng đã chọn (`grow(0)`), và `PanelWidthLawsTest` kéo từng thanh chia ở cả hai giao diện rồi khẳng định nó đi đúng khoảng cách con trỏ đi, nội dung giữ cơ sở của nó và hai panel nằm trong cửa sổ với mọi cửa sổ và độ rộng đã chọn, và một lần di chuyển tốn một view, không command và không ghi cài đặt cho tới khi thả nút (`FrameBench resize` đo: một lần di chuyển là một view 1,1 đến 1,7 ms và một layout 0,6 đến 0,9 ms). Các pane chia đôi giữ 160 px mỗi bên (`Panes.clampRatio`). Chiều cao panel terminal cũng bị giới hạn: một cột trả lại chiều cao cố định có `shrinkTo` khi các phần tử giãn của nó đã hết chỗ (`LayoutShrinkToTest`), và mép của nó kéo 1:1 từ chiều cao đang hiển thị.
