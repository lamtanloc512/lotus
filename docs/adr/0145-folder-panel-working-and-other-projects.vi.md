# 145. Panel thư mục hiện project đang làm và các project khác thành các phần gập được

> Bản tiếng Anh: [0145-folder-panel-working-and-other-projects.md](0145-folder-panel-working-and-other-projects.md). Giữ hai bản đồng bộ trong cùng một commit.

- **Ngày:** 2026-12-14
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Trong Editor view, muốn mở project khác chỉ có bộ chọn project trên title bar hoặc
  thanh bên của Agent view, và dòng gốc của cây không gập được: bấm vào không làm gì.

## Quyết định

**Hai phần, mỗi phần gập bằng tiêu đề của nó** (`ui.files.FolderView.panel`): Working Project, cây
của thư mục đang mở cùng các nút của nó (chấm chưa sẵn sàng, `ReadinessBar.dot`, Expand Selected,
Collapse All, tuỳ chọn), và Other Projects, các project đã lưu ngoài project đang mở kèm số lượng,
mỗi project một dòng gồm tên và đường dẫn, bấm vào thì mở (`FilesMessage.Open`). Cây cao hết panel;
Other Projects cao tối đa 64 space bên dưới, và chiếm chỗ khi phần đang làm bị gập. Các dòng của nó
được giữ khi danh sách và theme không đổi.

**Phần nào đang gập là state**: `Panel.Sections(working, root, others)`, gập bằng
`PanelMessage.Fold(Panel.Section)`. Bấm dòng gốc thì gập cây (`Section.ROOT`), và khi đó
`ProjectTree.rows` chỉ liệt kê dòng gốc. Reveal một file (`PanelRules.revealed`) mở lại phần đang làm
và dòng gốc.

**Project nào là "khác"** là hàm thuần: `PanelRules.others(projects, owner, root)` giữ thứ tự các
project đã lưu, bỏ project của thư mục đang mở (owner khi git chỉ ra) và các bản lặp.

## Hệ quả

- Luật: `PanelSectionsLawsTest` (gập một phần hai lần thì mọi phần như cũ, gập một phần không đổi các
  phần khác; các project khác giữ thứ tự và bỏ project đang mở); end to end `StudioProjectsPanelTest`;
  ảnh `studio-tree-projects` và `studio-tree-root-folded`.
- `lotus-parity` tìm panel của Studio qua tiêu đề Working Project, và liệt kê panel là khác biệt đã
  biết so với `lotus-pad` đã deprecated.
- Trạng thái gập chỉ sống trong lần chạy; file workspace chưa lưu nó.
