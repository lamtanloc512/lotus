# 147. Terminal di chuyển giữa panel và vùng editor

> Bản tiếng Anh: [0147-terminals-move-between-panel-and-editor.md](0147-terminals-move-between-panel-and-editor.md). Giữ hai bản đồng bộ trong cùng một commit.

- **Ngày:** 2026-12-14
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Terminal chỉ nằm trong panel dưới editor, các tab đứng yên theo thứ tự được tạo:
  không sắp xếp lại được, không hiện được cạnh một file, không tách thành một pane được.

## Quyết định

**Mỗi terminal hiện ở một chỗ, panel hoặc vùng editor.** Các terminal vẫn là một giá trị
(`Terminals`, mọi chương trình đang chạy); `Terminals.docked` nêu những terminal đang ở vùng editor,
`panel()` là phần còn lại. Trong editor, terminal là một tab, `Tab.Term(file, id)`, file của nó là
đường dẫn đại diện (`TermPaths`: `.terminal/<id>`), thân là lưới của terminal (`TerminalView.screen`)
và pill là tiêu đề kèm icon terminal.

**Kéo tự do**: một tab của panel (`TerminalMessage.DragTab`) thả lên một tab khác của panel thì chiếm
chỗ tab đó (`TerminalRules.moved`); thả lên dải tab hay giữa một pane, hoặc editor đang trống, thì
thành một tab ở đó, thả lên mép pane thì tách pane (`Docking.dragged`, qua chính luật thả của pane với
`from` -1). Một tab terminal trong editor thả lên dải tab của panel thì quay về đó và được hiện
(`Docking.draggedFromEditor`, từ `PanesMessage.DragTab`). Trong lúc kéo, dải tab của panel đánh dấu chỗ
sẽ đáp bằng một vạch, các pane bằng các vùng của chúng. Các bước này cũng là lệnh, Move Terminal to
Editor Area và Move Terminal to Panel, và có trong menu chuột phải của tab.

**Hai bên luôn khớp nhau** (`TerminalsFollowTabs`, `Docking.kept`): đóng tab editor của một terminal
thì dừng terminal đó, như đóng tab của nó trong panel; terminal kết thúc thì tab editor của nó đóng theo.

## Hệ quả

- Các pane giữ dấu thả từ bên ngoài cho tới khi lần kéo kết thúc (`PanesRules.settle`), và giữ cả khi
  không có tab nào mở (`Panes.sync`).
- Terminal ở vùng editor quay về panel ở lần mở sau: workspace lưu thư mục của các terminal, không lưu
  chỗ chúng hiện.
- Luật: `TermPathsLawsTest`, `DockingLawsTest` (docked đúng khi editor có tab; đi rồi về thì hiện trong
  panel; đóng tab thì dừng terminal, `kept` idempotent), các luật của panel trong `TerminalRulesTest`
  qua docking, undocking và moving; end to end bằng con trỏ, `StudioTerminalDockTest`, với ảnh
  `studio-terminal-*`.
