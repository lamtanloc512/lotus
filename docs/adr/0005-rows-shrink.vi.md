# 5. Hàng co

> Bản tiếng Anh cho agent: [0005-rows-shrink.md](0005-rows-shrink.md).

- **Ngày:** 2026-12-02
- **Trạng thái:** Đã chấp nhận

## Quyết định

Hàng co các con bị tràn như `flex-shrink: 1` của CSS, không bao giờ dưới min-content. Con có hạng nhường (`giveUp(n)`) trả bề rộng trước các con còn lại, hạng cao nhất trước, và về 0 nếu phải; chữ có `keepEnd()` bị cắt ở đầu, thay bằng dấu "…". Thanh trạng thái của Lotuspad dùng cả hai (xem Thanh trạng thái, 2026-12-04).
