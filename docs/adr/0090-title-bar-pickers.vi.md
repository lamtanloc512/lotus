# 90. Bộ chọn dự án và nhánh trên thanh tiêu đề

> Bản tiếng Anh, dành cho agent: [0090-title-bar-pickers.md](0090-title-bar-pickers.md). Sửa bản này thì sửa cả bản kia trong cùng commit.

- **Ngày:** 2026-12-08
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Thư mục đang mở và nhánh của nó chỉ hiện ở thanh bên: bảng Projects và dòng nhánh của trang Git
  ([ADR 0018](0018-git.vi.md)). Khi thanh bên đóng, hay đang ở trang khác, không chỗ nào trong cửa sổ cho biết đang
  làm ở dự án nào, nhánh nào, và muốn đổi thứ nào cũng phải mở thanh bên. Thanh tiêu đề ([ADR 0007](0007-window-chrome.vi.md))
  còn chỗ ngay sau nút chuyển Agent/Editor.

## Quyết định

- **Hai nút nhẹ** sau nút chuyển Agent/Editor, ở cả hai chế độ xem và trên thanh của mọi nền tảng (macOS sau phần chừa
  cho các nút cửa sổ, Windows và Linux ở cùng chỗ đó): tên dự án (tên thư mục đang mở), và nhánh kèm biểu tượng nhánh
  git, hoặc id ngắn của commit khi HEAD tách rời (`TitlePickers.buttons`). Nút nhánh chỉ có khi thư mục nằm trong một
  repository. Nó đọc nhánh từ `Changes.State.repo`, tức trạng thái mà watcher vẫn đọc lại mỗi khi `.git` hay một ref
  đổi, nên nó theo kịp một lần checkout hay commit làm ngoài Lotuspad mà không phải đọc thêm gì.
- **Chúng nhường chỗ trước.** Mỗi nút có hạng nhường (nhánh 2, dự án 1) và cắt phần thừa, nên khi cửa sổ hẹp, nhánh bị
  cắt trước, rồi tới tên dự án, trước khi các tab mất chút bề rộng nào. Thanh vẫn giữ `dragWindow()`; hai nút bấm
  được, nên kéo bắt đầu trên chúng không dời cửa sổ, như mọi nút khác trên thanh.
- **Bộ chọn là một popover dưới nút của nó** (`Kit.popover` tại `Anchor` của nút): một ô lọc theo những gì gõ vào và
  một danh sách tối đa `Picking.SHOWN` dòng; ↑ ↓ để đi, Enter để chọn, Escape hay bấm ra ngoài để đóng. Trạng thái của
  nó là `TitlePickers.Open` trong `Palette.State.title`, cạnh trạng thái của bộ chọn theme; mỗi lúc chỉ mở một bộ chọn.
- **Bộ chọn dự án** liệt kê những gì bảng thư mục liệt kê là dự án (`PadView.folders`: dự án đang làm trước, có dấu
  chọn, rồi các dự án khác theo thứ tự thêm vào), mỗi dòng kèm thư mục cha, và Open Folder… (`Pad.OpenFolder`, ⌘O).
  Chọn một dự án là gửi `Projects.Open`, đúng thông điệp của bảng Projects.
- **Bộ chọn nhánh** hỏi `GitPort.branches` và `GitPort.worktrees` trong một lệnh khi nó mở (hiện "Reading the
  branches…" cho tới lúc đó; lỗi thì đóng lại kèm một thông báo). Nó liệt kê các nhánh cục bộ theo thứ tự git đưa ra,
  nhánh hiện tại có dấu chọn và mỗi nhánh kèm ↑ ↓ so với upstream, rồi các worktree khác của repository, rồi Create
  Branch…. Chọn một nhánh là gửi `GitPanel.Ask`; một nhánh đang được checkout ở worktree khác (git sẽ từ chối chuyển
  sang) thì mở worktree đó bằng `Projects.Open`, dòng của một worktree cũng vậy. Create Branch… biến ô lọc thành ô đặt
  tên nhánh mới; Enter tạo nó tại HEAD và checkout (`GitPanel.SwitchTo(name, true)`, chỉ đưa ra khi
  `GitPanel.validBranch` nhận cái tên đó).
- **Chuyển nhánh khi cây đang dở thì hỏi trước.** `GitPanel.Ask(branch)` chuyển ngay khi cây sạch, còn không thì hỏi
  trước qua một alert ([ADR 0085](0085-alerts-and-toasts.vi.md)): thay đổi ở các file được theo dõi sẽ đi theo sang
  nhánh mới, hoặc git từ chối chuyển. Dở là theo `GitPanel.dirty`: có một mục bị sửa, đổi tên hay xung đột; file chưa
  theo dõi và file bị bỏ qua không tính. Menu nhánh của trang Git (`Menus.Branches`) gửi cùng thông điệp đó, nên cả hai
  chỗ chuyển nhánh như nhau.
- **Bộ lọc.** `TitlePickers.filter(items, name, typed)` giữ những mục có tên chứa mọi từ đã gõ, không phân biệt hoa
  thường, theo đúng thứ tự cũ. Các dòng là những mục đã lọc, rồi tới các hành động (Open Folder…, Create Branch…), luôn
  còn đó dù gõ gì.
- **Trình đọc màn hình.** Mỗi nút là một button tên "Project …" hay "Branch …" kèm trạng thái mở; bộ chọn đang mở là
  một dialog tên "Open project" hay "Switch branch", chứa một list tên "Projects" hay "Branches" gồm các list item kèm
  trạng thái được chọn và đang trỏ tới.

Các luật trong `TitlePickersLawsTest`: không gõ từ nào thì giữ mọi mục theo thứ tự; những gì giữ lại là một dãy con
mà tên chứa mọi từ; gõ thêm không bao giờ làm một mục quay lại; tên của chính một mục giữ được nó; các hành động luôn
đứng cuối sau những mục đã lọc; cây là dở đúng khi có file được theo dõi bị sửa hay xung đột. `TitlePickersTest` chạy
cả hai bộ chọn không cửa sổ: mở, lọc, chọn bằng phím, alert khi cây dở, nhánh ở worktree khác, Create Branch…, nút
nhánh theo trạng thái và biến mất ngoài repository, và cây cho trình đọc màn hình. Ảnh: `TitleShots` (Lotus Light và
Lotus Dark, khi đóng, khi mở từng bộ chọn, chế độ Agent, cửa sổ hẹp).
