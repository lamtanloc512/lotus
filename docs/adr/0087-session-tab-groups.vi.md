# 87. Nhóm tab session, và session có worktree đã bị xoá

> Bản tiếng Anh, dành cho agent: [0087-session-tab-groups.md](0087-session-tab-groups.md). Sửa bản này thì sửa cả bản kia trong cùng commit.

- **Ngày:** 2026-12-07
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Agent giao việc cho bot ([ADR 0076](0076-bots-and-spawned-sessions.vi.md)) mở mỗi session nó khởi
  động thành một tab, ở cuối dải tab. Vài session, mỗi session khởi động ba bốn session khác, là dải tab không còn cho
  thấy ai làm cho ai, và một bot đang chờ lẫn giữa các tab khác. Bot làm việc trong một worktree vẫn giữ session sau
  khi worktree bị xoá; mở session đó thì cửa sổ chuyển vào một thư mục không còn nữa, nhớ nó là thư mục gần nhất và
  thêm nó thành một project.

## Quyết định

- **Nhóm sinh ra từ việc ai khởi động ai**, không ai tạo tay. `TabGroups` (thuần, luật trong `TabGroupsLawsTest`)
  đọc `Bots.State.spawned`: session do session khác khởi động thì vào nhóm của tổ tiên gốc (đầu dòng những session đã
  khởi động nó); một gốc có ít nhất một tab trong nhóm thì đứng đầu một nhóm; session không ai khởi động và không khởi
  động ai là tab thường, như trước. `TabGroups.segments(tabs, spawned, state)` cắt dải tab thành các tab `Plain` và các
  `Group`; nhóm đứng ở chỗ tab đầu tiên của nó và giữ mọi tab của nó theo thứ tự tab, nên các tab của nhóm nằm cạnh
  nhau.
- **Chỗ đặt.** `Layout.tabs` luôn được sắp lại (`TabGroups.ordered`) mỗi khi quan hệ khởi động hay trạng thái nhóm
  đổi (`Layout.bots`, `Layout.groups`): tab vừa được khởi động, mở ở cuối, sẽ nằm ngay sau tab cuối của nhóm nó.
- **Giao diện**, gần với nhóm tab của trình duyệt: một chip trước các tab của nhóm (`Kit.groupChip`, dùng chung được:
  một viên thuốc canh giữa theo các tab và thấp hơn tab 2 px ở cả trên lẫn dưới (`Kit.GROUP_CHIP_INSET`, vì một viên tô kín trông to hơn một tab không tô), bo tròn như nút chuyển Agent/Editor, tô kín bằng sắc màu, chữ màu `Kit.groupInk`, tức màu nền trang hoặc màu chữ, màu nào nổi hơn trên
  nó) mang tiêu đề của session gốc cắt còn 16 ký tự, một mũi tên cho biết nhóm đang gập hay mở, một đường 2 px
  cùng sắc màu chạy dưới chip và các tab (`Kit.group`, `Kit.groupLine`) có khoảng hở giữa nó và mỗi tab
  (`Kit.groupMember`), và tab đang hiện được đóng khung như trình duyệt vẽ (`Kit.groupCurrent`): viền theo sắc màu ở
  cạnh trên và hai bên, nhô cao hơn các tab bên cạnh 3 px (`Kit.GROUP_LIFT`) mà chữ vẫn ngang hàng với chữ của chúng, hở ở dưới, hai cạnh bên uốn cong ra hoà vào đường kẻ. Mỗi đoạn cong là một `Drawing` nhỏ (vì một
  box chỉ có một bán kính và một viền cho mọi cạnh) do phần tử đứng cạnh tab đang hiện mang theo (`Kit.Beside`,
  `Kit.groupEnd` khi tab đang hiện đứng cuối), cạnh bên chạy thẳng xuống rồi rẽ vào đường kẻ bằng một
  cung phần tư tròn đúng bằng góc trên của đường viền, khoảng hở từ chip hay tab tới đường viền là `space(1)`. Mọi phần tử đều chừa sẵn chỗ cho đường viền và
  đoạn cong cuối, dù có đang hiện hay không, nên chọn tab khác không làm tab nào xê dịch. Sắc màu là một trong `Kit.hues()` (xanh dương, tím
  hồng, xanh lơ, xanh lá, vàng, đỏ: các màu ANSI theo chế độ sáng tối của theme), chọn theo hash tên file của session
  gốc (`Library.files`), nên mở lại app vẫn ra đúng màu đó; id của session được cấp lại mỗi lần mở app nên không dùng.
- **Gập nhóm.** Bấm chip để gập nhóm (`Harness.ToggleGroup`): tab gốc ở lại, các tab khác ẩn đi, và chip hiện `+n`
  cho số tab bị ẩn, một spinner kèm số tab đang làm việc, và một chấm cùng màu chữ của chip khi có tab đang chờ người dùng, lúc đó
  chip nhấp nháy (`Kit.pulse`). Gập nhóm của session đang hiện thì session gốc được hiện thay.
  Gập nhóm không bao giờ ẩn tab của session đang hiện (`TabGroups.Group.shown(current)`): khi gốc không có tab nào
  đang mở, session đang hiện vẫn hiện, tab của nó nằm cạnh chip. Hiện một session đang
  bị ẩn (từ History, nút Show của toast, `PickSession` từ bất cứ đâu) sẽ mở nhóm của nó (`Harness.showSession`).
- **Kéo.** Kéo chip là kéo cả nhóm (`Harness.DragGroup`, `TabGroups.movedGroup`): thả lên một tab thì nhóm nằm cạnh
  đoạn chứa tab đó, phía sau nếu kéo từ bên trái sang. Kéo một tab ra ngoài nhóm thì nó dừng ở mép nhóm
  (`TabGroups.movedTab`, mà `Layout.moved` dùng); thả một tab thường vào giữa nhóm thì nó nằm sau nhóm.
- **Menu.** Menu chuột phải của chip (`Menus.Group`): Collapse hoặc Expand Group, Ungroup (mọi tab của nhóm được tách
  ra, tab vẫn giữ), Close Group (hỏi trước qua `Alerts`, [ADR 0085](0085-alerts-and-toasts.vi.md); đóng các tab, giữ
  các session). Tab trong nhóm mà không phải gốc thì có thêm Remove from Group.
- **Giữ theo từng thư mục** trong workspace ([ADR 0046](0046-workspace-restore.vi.md)): `session-group <place>
  collapsed` cho gốc của nhóm đang gập và `session-group <place> apart` cho session đã bị tách khỏi nhóm
  (`Workspace.SessionTab.collapsed`, `apart`). File không có các dòng này vẫn đọc như trước: không nhóm nào gập, không
  ai bị tách. Khi khôi phục, các tab được xếp theo thứ tự đã lưu bằng `Layout.arranged`, giữ nhóm nguyên vẹn. Xoá một
  session thì quên luôn trạng thái gập và việc tách nhóm của nó (`TabGroups.State.kept`, trong `Harness.State.without`).
- **Session hiện cùng session đã khởi động nó.** `Harness.shownTabs` hiện một tab nếu tổ tiên gốc của nó thuộc
  project đang làm, dù bản thân session làm việc ở đâu, nên một nhóm không bao giờ bị chia giữa các project. Mở
  project hay khôi phục workspace của nó vẫn giữ session đang hiện như thế (`Harness.ofWorkingProject`).
- **Session có thư mục đã mất thì chỉ đọc.** Hiện một session làm việc ngoài thư mục của cửa sổ không còn chuyển cửa
  sổ ngay: `showSession` chọn nó rồi hỏi bằng một command xem thư mục của nó còn không (`Harness.FolderChecked`). Còn
  thì cửa sổ đi theo như trước; mất thì cửa sổ ở yên, `Layout.gone` giữ câu trả lời, và mỗi lần session được hiện lại
  thì hỏi lại, dù nó được hiện bằng cách nào: `Pad.update` cho mọi bước đi qua `Harness.checked`, hàm này hỏi mà không
  đi theo khi id của session đang hiện đổi (xoá session đang hiện thì hiện session bên cạnh, mở một project, khôi phục
  workspace). Session đã mất thư mục vẫn hiện transcript, composer chỉ còn một dòng mờ nêu worktree đã bị xoá
  (`Harness.goneLine`), và tab của nó mờ đi kèm biểu tượng ổ khoá. `Harness.submit` và `Harness.send` từ chối nó bằng
  một toast (nên Enter, yêu cầu đang xếp hàng, steer của người dùng và yêu cầu tiếp theo từ bot không bao giờ tới
  backend), và `message_session` trả lời rằng session chỉ đọc. Command của `send` xem lại một lần nữa trước khi
  backend chạy, phòng khi thư mục bị xoá sau lúc session được hiện: nó đánh dấu session đã mất và kết thúc lượt bằng
  dòng chỉ đọc. Compact Conversation và `/compact` cũng từ chối session đã mất như vậy (`Harness.compact`), nên không
  có bản tóm tắt nào được xin từ backend trong một thư mục đã mất.

## Hệ quả

- Chuyển sang thư mục của session khác giờ mất một vòng command; test hiện một session ở thư mục khác phải settle
  trước khi đọc `root()`.
- Dải tab tốn thêm một lượt qua các tab đang hiện mỗi frame (`TabGroups.segments`, tuyến tính, tra hash), và không tốn
  gì khi không session nào khởi động session khác. Số đo LongBench nằm trong `docs/research/stability.vi.md`.
- Bot không tự khởi động session (ADR 0076), nên hiện nay nhóm chỉ sâu một tầng; quy tắc vẫn đúng với dòng sâu hơn.

## Kiểm thử

- `TabGroupsLawsTest`: mỗi tab nằm trong đúng một đoạn; các tab của nhóm theo thứ tự tab và liền nhau sau khi sắp;
  sắp hai lần bằng sắp một lần; gập rồi mở lại thì như cũ; nhóm đang gập chỉ hiện gốc và tab
  đang hiện, nên gập nhóm không bao giờ ẩn tab đang hiện; session bị tách là tab thường;
  nhóm giữ đúng dòng của gốc; con mới nằm ở cuối nhóm; tab bị kéo vẫn ở trong nhóm; nhóm bị kéo vẫn nguyên; sắc màu
  ổn định; kept giữ đúng những gì các session đang mở nêu tên. Phép khứ hồi của `WorkspaceLawsTest` có cả nhóm gập và
  session bị tách.
- `TabGroupsTest`: session được khởi động vào nhóm của session khởi động nó, ở cuối nhóm; nhóm gập đếm tab ẩn, đang
  làm và đang chờ, nhấp nháy, và mở ra cho một session đang ẩn; gập nhóm của session con đang hiện thì hiện gốc, hoặc giữ tab
  của con khi tab của gốc đã đóng;
  Ungroup và Remove from Group giữ tab và được lưu; Close Group hỏi trước rồi chỉ đóng tab; chip kéo cả nhóm và tab vẫn
  ở trong nhóm; workspace giữ nhóm gập và session bị tách, và đọc được file cũ; session có worktree đã mất giữ cửa sổ
  ở yên, hiện dòng chỉ đọc, từ chối Send và `message_session`, và làm việc lại khi thư mục trở lại; xoá session đang
  hiện để hiện một session đã mất, gửi vào một thư mục bị xoá sau khi session được hiện, và compact một session đã mất
  đều không tới backend. `WorkspaceTest`: session được mang lại lúc mở app mà worktree đã bị xoá thì chỉ đọc.
- `TabGroupShots` vẽ nhóm đang mở, nhóm gập với một session đang chờ, và một session chỉ đọc, sáng và tối.
