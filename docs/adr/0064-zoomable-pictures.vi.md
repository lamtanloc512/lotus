# 64. Ảnh phóng to được

> Bản đọc tiếng Việt của [0064-zoomable-pictures.md](0064-zoomable-pictures.md). Sửa cả hai trong cùng một commit.

- **Ngày:** 2026-12-05
- **Trạng thái:** Chấp nhận
- **Bối cảnh:** Tab ảnh và trình xem tệp của agent vẽ ảnh vừa với chỗ có sẵn, không lớn hơn kích thước gốc. Một ảnh chụp màn hình lớn không xem được ở kích thước gốc, còn ảnh nhỏ thì không phóng to được.

## Quyết định

Ảnh phóng to được (`Pictures`). Ảnh mở ở chế độ vừa khung. Thanh phía trên cho biết kích thước tính bằng pixel, Zoom Out và Zoom In, tỉ lệ (`Fit` hoặc phần trăm), cùng hai nút **Fit** và **100%**. Nhấp đúp sẽ chuyển giữa vừa khung và kích thước gốc. Khi đã zoom, ảnh được vẽ theo tỉ lệ đó so với kích thước gốc, ở giữa, trong một khung cuộn được cả hai chiều. Các tỉ lệ là những bậc cố định từ 10% tới 800% (`Pictures.STEPS`); từ chế độ vừa khung, một bậc sẽ tới 100%, vì view không biết tỉ lệ vừa khung trước khi layout. Phím zoom (⌘= ⌘− ⌘0, Ctrl trên các nền tảng khác: `view.zoom-in`, `view.zoom-out`, `view.zoom-reset`) đổi bậc của ảnh đang hiện khi tab đang mở là ảnh, còn không thì đổi cỡ chữ code. Tỉ lệ được giữ theo đường dẫn ảnh trong `Workspace.Live.zooms`, không ghi cùng workspace, nên tab ảnh của editor và trình xem tệp của agent (nơi mở ảnh khi bấm vào ảnh trong chat) hiện cùng một ảnh ở cùng tỉ lệ. Ảnh chưa có tỉ lệ nào được giữ thì vừa khung.

Luật trong `PicturesLawsTest` (một bậc luôn rơi vào một trong các bậc; bậc vào lớn hơn, bậc ra nhỏ hơn, trừ ở hai đầu; bậc ra hoàn tác bậc vào); headless trong `PicturesTest`.
