# 14. Ảnh

> Bản tiếng Anh cho agent: [0014-pictures.md](0014-pictures.md).

- **Ngày:** 2026-12-02
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Xem [`pictures.vi.md`](../research/pictures.vi.md)

## Quyết định

`Node.Picture` (`ui.picture(image)`) hiển thị một `Image`, giá trị giữ các byte đã mã hoá cùng định dạng và kích thước pixel đọc từ header bằng Java thuần (`Image.of`: PNG, JPEG, GIF, WebP, BMP; không bao giờ ném ngoại lệ), nên layout tính được kích thước mà không cần giải mã. Tạo ảnh một lần ở chỗ đọc file và giữ trong state. Layout giữ tỉ lệ khi một cạnh để tự do; `Layout.fit` vẽ ảnh trong hộp, ở giữa (`CONTAIN` hoặc `SCALE_DOWN`). Renderer giải mã mỗi instance một lần, giải phóng khi chương trình bỏ nó (weak reference) và giới hạn cache; ảnh không giải mã được là một ô mờ, không bao giờ là ngoại lệ.
