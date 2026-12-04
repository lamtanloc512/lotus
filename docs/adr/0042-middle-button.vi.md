# 42. Nút giữa chuột

> Bản tiếng Anh cho agent: [0042-middle-button.md](0042-middle-button.md).

- **Ngày:** 2026-12-04
- **Trạng thái:** Đã chấp nhận

## Quyết định

`Handler.OnMiddlePress` (`box.onMiddlePress(msg)`) gửi thông điệp của nó khi nút giữa (con lăn) nhấn xuống trên box; box sâu nhất có handler này dưới con trỏ nhận nó và không gì khác phản ứng (không press, menu, focus hay vùng chọn). Host đọc `MouseButton.MIDDLE` của JWM thành `Pointer.MiddleDown`; `Headless.middleClick` nhấn nó trong test; tree dump ghi `onMiddlePress`. Mọi tab trong Lotuspad đóng bằng nó như bằng nút đóng: file (trừ tab đã ghim), phiên, xem trước file trong panel agent và terminal. Luật trong `MenuHandlersTest`; `LotuspadTest.theMiddleButtonClosesATab`, `HarnessTest.theMiddleButtonClosesASessionTab`.
