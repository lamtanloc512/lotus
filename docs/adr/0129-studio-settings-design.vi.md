# 0129. Trang Settings của Lotus Studio có thiết kế riêng

> Bản đọc tiếng Việt của [0129-studio-settings-design.md](0129-studio-settings-design.md). Giữ hai bản khớp nhau trong cùng một commit.

- **Ngày:** 2026-12-11
- **Trạng thái:** Chấp nhận
- **Bối cảnh:** Trang Settings của Studio được vẽ giống của Lotuspad, và test `lotus-parity` giữ nó
  như vậy từng pixel trong mười cảnh. Các dòng nằm rời trên trang dưới những tiêu đề xám nhỏ, một
  lựa chọn có hơn bốn giá trị thì phải bấm mũi tên để duyệt qua, và các nút hành động là nút tô nền,
  nút chữ hoặc nút viền không có icon, nên khó thấy hành động của một dòng và không nhìn được hết một
  danh sách lựa chọn dài. Chủ dự án chọn cho trang của Studio một thiết kế riêng và để trang của
  Lotuspad như cũ.

## Quyết định

**Trang này là của riêng Studio; parity không còn so nó nữa.** `lotus-parity` bỏ các cảnh Settings
(`SETTINGS` và chín cảnh `SETTINGS_*`) cùng các vùng của chúng, bỏ luôn `PadParity.settingsSection`.
Phần còn lại của cửa sổ vẫn được so với Lotuspad.

**Các dòng của một nhóm nằm trong một khung.** `ui.settings.Actions.card` đặt các dòng của một nhóm
vào một khung bo góc có viền mảnh, nền nhạt và một đường kẻ mảnh giữa hai dòng; `Actions.heading`
ghi tên nhóm phía trên khung bằng cỡ chữ của phần thân. Mọi mục đều vẽ theo cách này: các thiết lập
theo nhóm (`SettingsView.grouped`), các dòng của General, file key map (danh sách phím vẫn là một
danh sách có viền), Appearance, công tắc của language server và danh sách server dưới Languages, và
các dòng của provider dưới tên của nó trong AI.

**Lựa chọn có hơn bốn giá trị mở một menu.** Thiết lập đó hiện giá trị đang dùng kèm một mũi tên chỉ
xuống; bấm vào thì mở `ContextMenu.SettingChoice(key)` tại chỗ con trỏ, được `MenuView` điền các giá
trị của thiết lập theo thứ tự, giá trị đang dùng có dấu chọn; chọn một giá trị thì gửi
`SettingsMessage.Set`. Từ bốn giá trị trở xuống vẫn là các ô segment, có hay không vẫn là công tắc.

**Nút hành động là nút viền mảnh có icon.** `Actions.button` vẽ mọi nút hành động trên trang (Open,
Reset, Check again, Sign in, Install, Remove, Add…, Import…) cỡ nhỏ, nền màu của trang, viền mảnh,
chữ đậm vừa và, khi có một icon nói được việc nó làm, icon đứng trước chữ. Nút chính của một hộp
thoại vẫn tô nền; các chip model vẫn ở dạng được chọn hoặc không. Chữ của một điều khiển nhỏ hơn
tên của hàng một bậc (12 px, icon 13 px), nên nút, các segment, hàng menu của một lựa chọn dài và
các chip model đọc như điều khiển bên cạnh hàng, chứ không như thêm một tiêu đề.

**Trang cho biết đang ở đâu.** Phần đầu ghi tên mục và một dòng nói mục đó đặt gì; cột bên nhóm các
mục lại (General, Appearance, Keymap; Editor, Languages & Tools, Search & Files; Window & Layout,
Panels, Terminal, Version Control; AI, Agent, Skills & MCP) có khoảng trống giữa các nhóm, trên chính
màu của trang.

## Hệ quả

- Settings của Studio và của Lotuspad giờ có thể khác nhau; một thay đổi ở trang của Lotuspad không
  được chép sang đây chỉ vì parity, và ngược lại.
- `SettingChoiceMenuTest`: menu của một thiết lập liệt kê mọi giá trị theo thứ tự, đánh dấu giá trị
  đang dùng và đặt giá trị được chọn; một key không ứng với lựa chọn nào thì không hiện gì.
- Các ảnh của `StudioShotsTest` (`studio-settings*`) cho thấy trang ở cả hai giao diện sáng và tối.
