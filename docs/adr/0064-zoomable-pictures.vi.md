# 64. Ảnh phóng to được

> Bản đọc tiếng Việt của [0064-zoomable-pictures.md](0064-zoomable-pictures.md). Sửa cả hai trong cùng một commit.

- **Ngày:** 2026-12-05
- **Trạng thái:** Chấp nhận
- **Bối cảnh:** Tab ảnh và trình xem tệp của agent vẽ ảnh vừa với chỗ có sẵn, không lớn hơn kích thước gốc. Một ảnh chụp màn hình lớn không xem được ở kích thước gốc, còn ảnh nhỏ thì không phóng to được.

## Quyết định

Ảnh phóng to được (`Pictures`). Ảnh mở ở chế độ vừa khung. Thanh phía trên cho biết kích thước tính bằng pixel, Zoom Out và Zoom In, tỉ lệ (`Fit` hoặc phần trăm), cùng hai nút **Fit** và **100%**. Nhấp đúp sẽ chuyển giữa vừa khung và kích thước gốc. Khi đã zoom, ảnh được vẽ theo tỉ lệ đó so với kích thước gốc, ở giữa, trong một khung cuộn được cả hai chiều. Các tỉ lệ là những bậc cố định từ 10% tới 800% (`Pictures.STEPS`); từ chế độ vừa khung, một bậc sẽ tới 100%, vì view không biết tỉ lệ vừa khung trước khi layout. Phím zoom (⌘= ⌘− ⌘0, Ctrl trên các nền tảng khác: `view.zoom-in`, `view.zoom-out`, `view.zoom-reset`) đổi bậc của ảnh đang hiện khi tab đang mở là ảnh, còn không thì đổi cỡ chữ code. Tỉ lệ được giữ theo đường dẫn ảnh trong `Workspace.Live.zooms`, không ghi cùng workspace, nên tab ảnh của editor và trình xem tệp của agent (nơi mở ảnh khi bấm vào ảnh trong chat) hiện cùng một ảnh ở cùng tỉ lệ. Ảnh chưa có tỉ lệ nào được giữ thì vừa khung.

Cử chỉ zoom mượt (2026-12-05): pinch trên trackpad, hoặc lăn wheel khi giữ phím command (⌘, Ctrl trên các nền tảng khác). Một box nhận cử chỉ đó bằng `Box.onZoom`, nhận một `lotus.api.Pinch`: hệ số, vị trí con trỏ trong box và kích thước box. Box sâu nhất dưới con trỏ có nhận thì được nhận; `onZoom` riêng của editor vẫn đổi bậc cỡ chữ code trước. Wheel phóng box theo `exp(-dy × Interaction.WHEEL_ZOOM)`. JWM báo các ngón tay trên trackpad nhưng không báo cử chỉ, nên `lotus.desktop.Pinches` tự nhận ra pinch: khi có đúng hai ngón đặt xuống và khoảng cách giữa chúng đã đổi hơn 6% so với lúc đặt xuống, mỗi lần di chuyển gửi `Interaction.Pinch` kèm mức khoảng cách lớn lên, tại vị trí con trỏ; hai ngón giữ nguyên khoảng cách (cuộn) không bao giờ là pinch. Trên ảnh, kích thước box cho ra tỉ lệ vừa khung (`Pictures.fitted`), nên một cử chỉ phóng tỉ lệ từ cái đang hiện (`Pictures.Magnify`), đọc tỉ lệ giữ trong model để nhiều cử chỉ trước một khung hình được cộng dồn; dừng ở 800%, và thu nhỏ tới tỉ lệ vừa khung hoặc nhỏ hơn thì ảnh trở về vừa khung (`Pictures.magnified`). Các nút trên thanh và phím zoom đổi bậc tiếp từ chỗ cử chỉ để lại.

Luật trong `PicturesLawsTest` (một bậc luôn rơi vào một trong các bậc; bậc vào lớn hơn, bậc ra nhỏ hơn, trừ ở hai đầu; bậc ra hoàn tác bậc vào; một cử chỉ phóng đúng theo hệ số giữa tỉ lệ vừa khung và tỉ lệ lớn nhất, và cử chỉ ngược lại đưa về chỗ cũ; tỉ lệ vừa khung không bao giờ vượt kích thước gốc), `PinchesTest` (hai ngón tách ra thì phóng to, chụm lại thì thu nhỏ; hai ngón giữ khoảng cách không bao giờ là pinch; một hay ba ngón không bao giờ là pinch); headless trong `PicturesTest`.

Khi phóng to, ảnh đi theo con trỏ đang giữ nút trên nó (2026-12-05): box cuộn của nó kéo được (`box.pans()`, ADR 0016), nên có thể kéo nó đi như lấy tay đẩy, ngoài việc cuộn.

Ảnh phóng to di chuyển tự do (2026-12-06): có thể kéo hoặc cuộn nó vượt mép một nửa khoảng hiển thị (ADR 0016, `Scrolling.slack`), kể cả theo chiều nó vừa khung, nên phần nào của ảnh cũng đưa được ra giữa.
