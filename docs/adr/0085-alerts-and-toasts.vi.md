# 85. Alert để hỏi, toast để báo

> Bản tiếng Anh, dành cho agent: [0085-alerts-and-toasts.md](0085-alerts-and-toasts.md). Sửa bản này thì sửa cả bản kia trong cùng commit.

- **Ngày:** 2026-12-07
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Lotuspad hỏi trước khi xoá file hay bỏ thay đổi git bằng một toast có nút. Toast nằm ở góc màn hình, tự ẩn sau 8 giây, và có thể bị thông báo mới hơn đẩy mất. Bỏ một hunk thì phải bấm hai lần vào một nút đổi nhãn. Nhiều thao tác không hoàn tác được thì chẳng hỏi gì: xoá session, force push, hoàn tác một hunk thay đổi của agent trong review, xoá bot, gỡ extension hay language server, và đặt lại mọi cài đặt.

## Quyết định

- **Hai loại thông báo.**
  - **Alert** hỏi trước một thao tác khó hoàn tác. Người dùng trả lời xong mới làm tiếp được.
  - **Toast** chỉ báo: việc gì đó đã xong hay đã lỗi, kèm nhiều nhất một thao tác tiếp theo tuỳ chọn như Open, Show, Copy hay Try again.
- **Alert** là `Kit.alert(title, message, confirm, variant, go, cancel)`, một `Kit.modal` gồm:
  - một lớp nền mờ;
  - một panel có biểu tượng cảnh báo, câu hỏi làm tiêu đề, điều gì mất và điều gì còn, nút Cancel, và nút xác nhận kiểu destructive.

  Lớp nền mờ, Cancel và Escape gửi `cancel`. Chỉ nút xác nhận gửi `go`. Enter không làm gì, để một phím bấm theo thói quen không bao giờ chạy thứ mà alert canh giữ.
- **Trong Lotuspad**, `Alerts` (thuần):
  - `Alert(title, message, confirm, action)` là một giá trị.
  - `Alerts.Ask` mở một alert, thay chỗ alert đang mở nếu có. `Confirm` đóng nó rồi gửi action của nó qua toàn bộ update. `Cancel` đóng nó.
  - Alert đang mở được giữ trong `Toasts.State.alert`, phần state của những gì Lotuspad nói với người dùng.
  - Alert là một lớp nằm trên các dialog và thông báo. Nó hỏi được từ trong một dialog: một hunk trong dialog diff, hay trong review.
  - Khi alert đang mở, phím tắt của cửa sổ tạm dừng. Gốc cây chỉ nghe Escape, và Escape huỷ alert.
  - Nút hay mục menu nào cần hỏi thì gửi `Alerts.Ask` bọc message nó gửi trước đây, nên bản thân thao tác không đổi.
- **Những thao tác hỏi trước:**
  - xoá file (`Menus.DeleteAsk`);
  - bỏ thay đổi của các file (`GitPanel.DiscardAsk`) và của một hunk; cơ chế bấm hai lần `ArmDiscard` và `Diff.armed` đã bỏ;
  - xoá session;
  - force push;
  - hoàn tác một hunk trong review;
  - xoá bot;
  - gỡ extension hay language server;
  - đặt lại mọi cài đặt.
- **Những thao tác không hỏi:**
  - Undo Last Commit, vì thay đổi vẫn còn ở trạng thái staged;
  - Move to Trash, vì lấy lại được từ Thùng rác.
- **Giữ nguyên:** các dialog vốn đã hỏi và có nhiều điều hơn để nói (thay đổi chưa lưu, quay về một yêu cầu, gỡ plugin hay server trong Customize kèm tiến trình và lỗi, tin tưởng một project).

## Hệ quả

- Không thao tác nào phá huỷ công việc chạy chỉ sau một lần bấm. Thao tác nào cũng nêu thứ sẽ mất ngay trong tiêu đề alert.
- Toast không bao giờ là câu hỏi, nên thời gian tự ẩn và giới hạn bốn toast không còn ảnh hưởng tới an toàn.
- Mỗi lúc chỉ có một alert. Alert thứ hai thay alert thứ nhất, và chuyện này chỉ xảy ra khi chương trình hỏi hai lần mà người dùng chưa trả lời.

## Kiểm thử

- `AlertsLawsTest`:
  - các luật trên mọi chuỗi ask, confirm và cancel: confirm gửi action của alert đang mở đúng một lần rồi đóng nó; cancel không gửi gì; khi không có alert nào thì cả hai đều không đổi model; toast giữ nguyên;
  - headless: xoá file thì hỏi trước; Escape giữ file; Enter giữ file; nút Delete xoá file;
  - alert mở trên dialog Settings được vẽ phía trên dialog, và Cancel để dialog vẫn mở;
  - `drawsAnAlertWhenAskedTo` render alert ở giao diện sáng và tối.
