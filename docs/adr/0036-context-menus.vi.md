# 36. Menu chuột phải

> Bản tiếng Anh cho agent: [0036-context-menus.md](0036-context-menus.md).

- **Ngày:** 2026-12-03
- **Trạng thái:** Đã chấp nhận

## Quyết định

menu mở như macOS mở. `Anchor.placement(w, h, margin)` (thuần, `lotus.api`): với chuột phải, góc cách con trỏ `Anchor.POINTER_GAP` (2 px); hết chỗ bên phải thì lật sang bên trái con trỏ, hết chỗ bên dưới thì mở lên với đáy ở con trỏ, và chỉ lật khi buộc phải; menu không vừa cả trên lẫn dưới lấy phần chỗ rộng hơn làm chiều cao và cuộn bên trong (`Kit.contextMenu`), menu cao hơn cửa sổ thì lấp đầy cửa sổ; với nút được bấm, menu treo cách nút `BUTTON_GAP` bên dưới (hoặc bên trên), thẳng với mép trái hoặc mép phải. Nó giữ hai đơn vị của kit cách mép cửa sổ khi cửa sổ chứa được. Anchor là vị trí con trỏ lúc bấm (`Pointer.contextMenuAt`, `HitTest.pressMessage` cho hộp của nút), không bao giờ là góc của một hàng. Khung phóng ra từ góc ở anchor (`Motion.popFrom`: phép co về gốc, viết thành độ dời giữ gốc đứng yên, nên bộ vẽ không đổi), ngắn và không nảy; hộp vào là chính khung, đúng cỡ của nó, vì một hộp bị kéo dãn ra cửa sổ co quanh tâm của nó từng làm khung trượt đi. Menu của editor dài (36 dòng), nên với con trỏ giữa cửa sổ nó lấy chỗ bên dưới hoặc bên trên và cuộn; Open Context Menu at the Caret (⇧F10) mở nó từ bàn phím, treo từ con trỏ văn bản. Luật: `AnchorPlacementLawsTest` (nằm trong cửa sổ khi vừa, góc ở con trỏ khi vừa theo hướng đó, chỉ lật khi buộc phải, cuộn trong chỗ rộng hơn, treo từ mép nút), `MenuPlacementTest` (mọi hộp chuột phải của cả hai view, mọi loại menu ở giữa, mép phải, đáy và góc, mọi nút mở một menu, ở hai cỡ cửa sổ, đọc từ cây đã đặt chỗ).
