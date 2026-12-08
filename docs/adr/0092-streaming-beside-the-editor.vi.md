# 90. Câu trả lời đang stream bên cạnh editor

> Bản đọc tiếng Việt của [0092-streaming-beside-the-editor.md](0092-streaming-beside-the-editor.md). Sửa bản này thì sửa bản kia trong cùng commit.

- **Ngày:** 2026-12-08
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Lotuspad bị giật khi agent stream câu trả lời trong lúc view Editor và cuộc trò chuyện nằm cạnh nhau. `FrameBench beside` (mở một file Java 3.000 dòng, cuộc trò chuyện ở panel bên phải, 80 mẩu mỗi giây) cho thấy phần transcript tốn đúng như khi đứng một mình, nhưng frame nào cũng dựng lại pane của editor, layout lại các node mới của nó và tính lại dòng, màu cú pháp và minimap, dù không có gì nó hiển thị thay đổi. Mỗi frame cấp phát 3,4 MB, trong khi cuộc trò chuyện một mình chỉ 1,4 MB. Mỗi mẩu stream còn là một bước `update` riêng, và mỗi bước sao chép danh sách item của session. Xem [`stability.vi.md`](../research/stability.vi.md), "Câu trả lời đang stream bên cạnh editor".

## Quyết định

Khi chỉ agent thay đổi, không có gì khác bị làm lại.

- **Các mẩu liền nhau là một bước.** `Program` có `joins`: một message làm đúng việc của hai message liền nhau, nếu có (`Program.withJoins`, `Program.joined`). `Loop.frame` áp một dãy message mà chương trình ghép được thành một message duy nhất, nên các mẩu của một stream đến trong cùng một frame là một bước `update`, giữ nguyên thứ tự. Message báo một fault không bao giờ được ghép, và phép ghép nào ném lỗi thì không ghép gì và thành một fault. Chương trình không có `joins` thì không đổi. Luật (`JoinLawsTest`): một frame kết thúc ở đúng chỗ việc áp từng message một kết thúc, mỗi dãy một bước. Lotuspad ghép hai mẩu của cùng một câu trả lời hoặc cùng một đoạn suy nghĩ của cùng một session (`Harness.join`: hai đoạn chữ nối tiếp nhau). Luật (`StreamJoinLawsTest`, qua toàn bộ `update`): message đã ghép cho ra đúng model mà hai message cho ra.
- **Vùng chữ của view Editor được vẽ từ model không có harness.** `PadView.text` vẽ các thanh tìm kiếm và thanh khác, thanh inline assist và các pane của editor từ `m.harness(PadView.STILL)`, một harness cố định, và giữ lại lần vẽ cuối: model chỉ khác ở harness thì nhận lại đúng các node cũ, và layout tiếp quản chúng nguyên vẹn ([ADR 0059](0059-incremental-frames.vi.md)). Khoá là chính model đó, so bằng `equals`; các trường không đổi vẫn là cùng instance. Luật (`TextAreaMemoLawsTest`): vẽ từ model hay từ model có `STILL` thì vùng chữ như nhau (nó không đọc gì từ harness); khi chỉ harness thay đổi, nó là cùng một instance. Sidebar, activity bar, thanh tiêu đề và thanh trạng thái vẫn đọc harness và được dựng lại mỗi frame.
- **View của một editor được giữ theo những gì vẽ ra nó.** `Editors.view` trả lại view đã vẽ lần trước cho một editor khi box đã layout, node và bộ đo chữ là cùng instance, `Area` của nó vẽ ra như nhau (bằng nhau ở mọi trường trừ `usedAt`, lúc nó hiện trên màn hình lần cuối), và độ lệch minimap, focus, nhịp nháy con trỏ và vị trí chuột bằng nhau; nếu không thì tính lại (`Editors.draw`). Mỗi editor giữ một view, tối đa 32 editor. Luật (`EditorViewMemoLawsTest`): sau bất kỳ chuỗi gõ phím, phím lệnh, cuộn, di chuột và thời gian nào, view đã giữ bằng view tính lại từ đầu.

`FrameBench beside` ở 2.000 item, vẽ bằng cách ghi picture như host macOS, trung vị của hai lần chạy: một frame stream trước là 3,49 và 3,64 ms, sau là 2,03 và 1,39 ms; mỗi frame cấp phát 3,4 MB trước, 1,6 MB sau. Cuộc trò chuyện một mình không đổi. Bảng đầy đủ ở `stability.vi.md`.

Chưa làm ở đây: `Session.apply` vẫn sao chép danh sách item của session mỗi bước, giờ là mỗi frame một lần thay vì mỗi mẩu một lần. Painter vẫn ghi lại hình vẽ của editor mỗi frame; luồng render phát lại nó trên GPU.
