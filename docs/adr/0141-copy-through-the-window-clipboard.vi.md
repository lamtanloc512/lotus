# 141. Chương trình copy qua clipboard của chính cửa sổ

> Bản tiếng Anh: [0141-copy-through-the-window-clipboard.md](0141-copy-through-the-window-clipboard.md). Giữ hai bản đồng bộ trong cùng một commit.

- **Ngày:** 2026-12-14
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Runtime chỉ đưa chữ lên clipboard khi người dùng tự Copy trong ô nhập, editor hay
  chữ đang chọn (`Interaction.Copy`, host đặt bằng clipboard của JWM). Một chương trình tự copy —
  Copy Session ID, Copy Path, Copy and Trim, vùng chọn và OSC 52 của terminal, Copy Diagnostics của
  Lotus Studio — phải chạy một chương trình khác để làm việc đó (`pbcopy`, `clip`, `wl-copy`, nếu
  không thì `xclip`), nên trên Linux không có wl-clipboard hay xclip thì không copy được gì và báo lỗi.

## Quyết định

**`Cmd.copy(text)`**, một lá mới của `lotus.api.Cmd`: vòng lặp trao chữ cho một bộ copy mà host đặt
(`Loop.onCopy`) ngay khi lệnh bắt đầu, và nó không gửi message nào. Desktop host đặt chữ bằng
clipboard của JWM trên luồng UI, như khi người dùng tự Copy; headless host giữ nó làm clipboard của
mình để test đọc.

**Lotus Studio copy qua nó.** `Copies.copy(text, then)` là việc copy rồi tới message mà câu trả lời
của request cũ tạo ra (`Copies.texts` đọc những gì một lệnh copy, cho test); `CopyText`, performer
của nó và `DesktopCommands.copy` đã bỏ. Copy Diagnostics giờ chỉ gom chữ ngoài luồng UI, còn handler
thì copy.

## Hệ quả

- Copy không cần cài chương trình nào trên mọi hệ thống, và chạy giống như khi người dùng tự Copy.
- Luật: `CopyCmdTest` (một lần copy tới được clipboard và không gửi gì); các test handler đọc
  `Copies.texts`; `StudioAgentHeaderTest` copy id của session.
