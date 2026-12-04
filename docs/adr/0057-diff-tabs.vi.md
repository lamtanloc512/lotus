# 57. Tab cho diff

> Bản tiếng Anh cho agent: [0057-diff-tabs.md](0057-diff-tabs.md).

- **Ngày:** 2026-12-04
- **Trạng thái:** Đã chấp nhận

## Quyết định

dialog diff của git mở to hơn (1240 × 820, `GitPanel.DIALOG_WIDTH` và `DIALOG_HEIGHT`) và phần đầu của nó có nút
**Open in New Tab** (`GitPanel.OpenInTab`): nhấn thì dialog đóng lại, sang editor view và mở đúng những hunk đó thành
một tab của editor (`Pad.Diff`, vẽ bởi `GitPanel.tab`), rộng bằng editor, để đọc diff của cả file mà không có panel
che ngang. Tab giữ patch như dialog đã đọc và không có nút: stage, unstage và discard ở lại trong dialog và trang git,
nên chỉ một chỗ đổi index, và một tab không đổi được thì đọc đúng như nó đang là (`As the diff was`). Tab không nhận
file nào (`Tab.path()` rỗng), nên không gì lưu, theo dõi hay nạp lại nó, và workspace restore bỏ nó ra như bỏ mọi tab
không có chữ của riêng mình. Dialog mở trong editor view không còn nút **Open in Editor** — file vốn đã mở thành tab ở
đó — và giữ lại lối ra khác; ở Agent view thì vẫn có. Dialog file và diff của Agent view theo cùng hai luật đó và mở ở
1180 × 820. Ví dụ: `GitEndToEndTest` (trong editor view không có Open in Editor; Open in New Tab mở một `Pad.Diff` có
các hunk và dòng đã đổi trên màn hình).
