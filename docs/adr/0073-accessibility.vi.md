# 73. Accessibility

> Bản đọc tiếng Việt của [0073-accessibility.md](0073-accessibility.md). Sửa bản này thì sửa bản kia trong cùng commit.

- **Ngày:** 2026-12-05
- **Trạng thái:** Chấp nhận. Bước 1 đã làm (2026-12-05), bước 2 đã làm (2026-12-06), bước 3 đã làm (2026-12-06), bước 4
  đã làm (2026-12-06), bước 5 đã làm (2026-12-06), bước 6 đã làm (2026-12-06); còn phải kiểm tay bước 3 và 4 trên Mac,
  bước 5 trên Windows, và bước 6 với trình đọc.
- **Bối cảnh:** Hiện không trình đọc màn hình nào đọc được một cửa sổ lotus-ui:
  - Box không có role, tên hay trạng thái.
  - Runtime không đưa cây nào cho hệ điều hành.
  - `lotus.platform`, nơi lẽ ra chứa phần này, mới chỉ dự kiến.

  VoiceOver trên macOS, Narrator và NVDA trên Windows, Orca trên Linux đều chỉ thấy một view trống. Phần đã có là nửa còn lại:
  - focus bàn phím và thứ tự Tab ([ADR 0017](0017-keyboard.vi.md));
  - giảm chuyển động ([ADR 0002](0002-animation.vi.md));
  - kiểm tra độ tương phản trong `Colors` ([ADR 0021](0021-looks.vi.md)).

  Mục tiêu: mọi control trong `lotus.kit` và mọi màn hình của Lotuspad đều tìm được, có tên, đọc được và thao tác được bằng trình đọc màn hình, trên cả ba hệ desktop. Mục tiêu này gồm cả chữ trong editor, ô nhập và terminal. Khi không có trình đọc nào đang nghe, mỗi frame phải tốn đúng như bây giờ.

## Ba hướng đã cân nhắc

- **A. Thư viện C của AccessKit qua FFM API.**
  - Một định dạng cây (node có role, tên, trạng thái, khung, con, text run và action).
  - Adapter tới NSAccessibility (macOS), UI Automation (Windows) và AT-SPI (Linux).
  - Giấy phép MIT hoặc Apache-2.0.
  - API C có đủ mọi phần cần dùng:
    - `accesskit_macos_subclassing_adapter_new`, `accesskit_windows_subclassing_adapter_new` và `accesskit_unix_adapter_new`, mỗi hàm nhận một callback activation, một callback action và một callback deactivation;
    - `accesskit_tree_update_*` và `accesskit_node_set_*` để mô tả node;
    - `*_update_if_active` để gửi thay đổi, không làm gì khi không có trình đọc nào nghe;
    - text run với độ dài và vị trí từng ký tự, `text_selection`, cùng hai action `SET_TEXT_SELECTION` và `REPLACE_SELECTED_TEXT`.
  - Cái giá: phải đóng gói và nạp một thư viện native cho mỗi nền tảng, do bên khác build.
- **B. Tự viết cầu nối cho từng nền tảng.**
  - macOS: NSAccessibility qua `Objc`, vốn đã thêm được class có method gọi ngược vào Java.
  - Windows: một COM provider của UI Automation qua FFM.
  - Linux: AT-SPI qua D-Bus.
  - Đây là ba khối việc lớn, tách rời nhau, mỗi khối có lỗi riêng. COM provider viết tay qua FFM rất khó làm đúng.
- **C. `javax.accessibility`.** Cần peer của AWT, mà cửa sổ của mình là của JWM chứ không phải AWT. Không dùng được.

## Quyết định

Chọn A. Ngữ nghĩa là dữ liệu trong `lotus.api`. Cây là một hàm thuần trong `lotus.core`. Cầu nối là một engine trong `lotus.desktop`. Làm thành sáu bước, mỗi bước có luật riêng.

**1. Ngữ nghĩa là dữ liệu (`lotus.api`)**

- `Access`, một giá trị đặt trên `Style` của box:
  - `role` (`lotus.api.Role`);
  - `label` và `description`;
  - `value`;
  - `checked` (`Checked`: bật, tắt, lẫn lộn);
  - `expanded`, `selected` và `disabled`;
  - `level` (heading, dòng của cây);
  - `live` (`Politeness`: lịch sự hoặc khẩn);
  - `hidden`.
- Nó là một monoid giống `Style`. Phép ghép làm theo từng trường, và bên phải thắng.
- Cách viết tắt: `box.role(Role.BUTTON)`, `box.label("Save")`, `box.checked(on)`.
- `Role` là một enum đóng, vừa đủ cho những gì kit và Lotuspad vẽ:
  - control: `BUTTON`, `LINK`, `CHECKBOX`, `SWITCH`, `RADIO`, `RADIO_GROUP`, `SLIDER`;
  - ô nhập chữ: `TEXT_FIELD`, `TEXT_AREA`;
  - tab: `TAB`, `TAB_LIST`, `TAB_PANEL`;
  - danh sách, cây và menu: `LIST`, `LIST_ITEM`, `TREE`, `TREE_ITEM`, `MENU`, `MENU_ITEM`, `MENU_BAR`;
  - hộp thoại và thông báo: `DIALOG`, `ALERT`, `STATUS`;
  - nội dung: `HEADING`, `IMAGE`, `PROGRESS`, `TOOLBAR`, `GROUP`, `REGION`, `SCROLL_VIEW`, `SPLITTER`, `TERMINAL`, `DOCUMENT`;
  - `TEXT`, chữ chỉ để đọc;
  - `NONE`: box không là node, và những gì nó chứa đứng vào box bao quanh nó.
- Box không ghi role thì nhận role từ chính nó, nên phần lớn một app chạy được mà không phải sửa gì:

  | Node | Role của nó |
  |---|---|
  | Có handler nhấn | `BUTTON` |
  | `Input` | `TEXT_FIELD` |
  | `Editor` | `TEXT_AREA` (`DOCUMENT` khi chỉ đọc) |
  | `Grid` | `TERMINAL` |
  | `Picture` hoặc `Drawing` | `IMAGE` |
  | `Graphic` không có label hay tooltip | bỏ ra ngoài |
  | Box cuộn | `SCROLL_VIEW` |
  | Thanh chia (`onDrag`) | `SPLITTER` |
  | Lớp stack nhận các lần nhấn | `DIALOG` |
  | Cột windowed, và mỗi con của nó | `LIST`, `LIST_ITEM` |
  | `Text` | `TEXT` |
  | Box khác | `GROUP` khi có label hay tooltip, nếu không thì không là node: những gì nó chứa đứng vào box bao quanh |

- **Tên** của box lấy từ cái đầu tiên mà nó có trong danh sách này:
  1. `label` của nó;
  2. `tooltip` của nó (nên mọi nút icon mà bộ đọc `Kit.tips` đặt tên đều đã có tên);
  3. với role được gọi tên theo những gì nó hiện (button, link, checkbox, switch, radio, tab, menu item, heading, tree
     item, slider, progress, image), chữ bên trong nó, ghép lại và cắt ở 256 ký tự. Bên trong role như thế, chỉ cái
     nhấn hay focus được, hoặc có role riêng, mới còn là node; phần còn lại là tên của nó.
  - Ô nhập không có label thì lấy placeholder làm tên, và giá trị của nó là `value`.
- `Cmd.announce(text, politeness)` nói một điều mà không dời focus, qua một live region duy nhất của cửa sổ. Hai chỗ dùng: một toast, và một lượt agent vừa xong.

**2. Cây (`lotus.core`, thuần)**

- `AccessTree.of(frame, focus, announcement, previous)` dựng cây từ frame đã đặt chỗ, `NodeId` đang focus,
  `Announcement` cuối cùng và cây lần trước:
  - role, tên và trạng thái;
  - focus, lấy từ `Interaction`;
  - khung: hình chữ nhật box được bố cục, và trên node cuộn thì kèm offset của nó; `AccessTree.screen(id)` trừ offset của
    các node cuộn bao quanh, ra đúng `Measured.screen`;
  - con theo thứ tự đọc.
- Mỗi cây đã layout chỉ đi một lượt, đặt cạnh `Index`. Bước nào không đổi `Measured` thì không dựng gì.
- **Dùng lại theo identity:**
  - Box đã đặt chỗ có node là cùng instance, với cùng trạng thái đọc từ `Interaction`, cho ra cùng instance node trong cây.
  - Bản cập nhật gửi cho nền tảng chỉ chứa các node khác lần trước. Một checkbox đổi thì gửi một node, dù phiên dài bao nhiêu.
- **Cuộn là một node.** Box cuộn mang offset của nó (`Offsets`, [ADR 0072](0072-compositor.vi.md)) như phép biến đổi riêng. Một lần cuộn chỉ đổi node đó, không đổi mọi dòng bên dưới.
- **Cột windowed** ([ADR 0061](0061-windowed-transcript.vi.md)) chỉ đưa ra những con đã được đặt chỗ. Mỗi con mang vị trí của nó trong tập và kích thước của tập, nên trình đọc vẫn nói "mục 812 trên 2.000".
- **Ẩn với trình đọc:**
  - ghost (`exit`);
  - lớp pass-through không có gì để đọc;
  - mọi thứ nằm dưới một lớp nhận các lần nhấn, giống cách macOS ẩn cửa sổ nằm dưới một sheet modal.
- **Chữ:**
  - `Input` và `Editor` đưa các dòng đang hiện ra dưới dạng text run. Mỗi run mang độ dài và vị trí từng ký tự lấy từ bộ đo chữ, caret và vùng chọn dưới dạng `text_selection`, và chỗ bắt đầu của từng từ.
  - Editor đưa các dòng đang hiện và dòng có caret. Trình đọc vẫn đi được theo ký tự, theo từ, theo dòng; file dài không bao giờ bị gửi nguyên cả file.
  - `Grid` của terminal đưa các hàng trên màn hình theo cùng cách.
- **Id:** mỗi `NodeId` có một id 64 bit ổn định, giữ trong một bảng có giới hạn, bỏ id của các box đã mất. Sub-id dùng để đặt tên các text run bên trong một box.

**3. Action là event (`lotus.core`)**

- Những gì trình đọc yêu cầu đến dưới dạng một event của `Interaction`, `Interaction.Read(action, target)` (`AccessAction`):
  - click, focus, cuộn tới cho thấy;
  - mở và đóng;
  - tăng và giảm;
  - hiện menu ngữ cảnh;
  - đặt vùng chọn, thay chữ đang chọn.
- Bước này biến nó thành đúng thứ mà cùng thao tác đó bằng chuột hay phím vốn đã gửi. Click vào một nút thì gửi message nhấn của nút đó, nên chương trình không có cách cư xử thứ hai.

**4. Cầu nối (`lotus.desktop`, OOP)**

- `AccessKit`, một engine cho mỗi cửa sổ (`AutoCloseable`).
- Nó nạp thư viện C của AccessKit qua FFM và tạo adapter của nền tảng:
  - **macOS:** `accesskit_macos_subclassing_adapter_new` trên content view của cửa sổ, lấy qua `Objc` từ cửa sổ của JWM.
  - **Windows:** `accesskit_windows_subclassing_adapter_new` trên HWND của cửa sổ. Adapter phải được tạo trước khi cửa sổ hiện, nên `Host` tạo nó trước `setVisible`.
  - **Linux:** `accesskit_unix_adapter_new`. Không cần handle của cửa sổ.
- **Không dựng gì cho tới khi có trình đọc nghe.** Callback activation khiến `Host` dựng cả cây một lần. Từ đó, sau mỗi frame tạo ra một `Measured` mới, `Host` gửi bản cập nhật qua `*_update_if_active`. Callback deactivation dừng việc này.
- **Thread.**
  - Callback có thể đến trên thread khác: của AT-SPI thì luôn như vậy, của Windows thì có thể.
  - Callback chỉ xếp `Interaction.Read` vào hàng đợi và đánh thức host, như các event của JWM.
  - Cây được dựng và gửi trên UI thread.
  - Trên macOS, các lời gọi của AppKit vốn đã đến trên UI thread.
- **Khi thiếu thư viện.** Thư viện thiếu hoặc không nạp được thì app chạy như bây giờ. `Report` báo việc đó một lần.

**5. Kit và Lotuspad**

- Mỗi component của `Kit` tự đặt role và trạng thái:
  - `toggle` → `SWITCH` có `checked`;
  - `segmented` → `RADIO_GROUP` gồm các `RADIO`;
  - `tab` → `TAB` có `selected`;
  - `menu` và `contextMenu` → `MENU` gồm các `MENU_ITEM`;
  - `modal` → `DIALOG`, lấy tên từ heading của nó;
  - `toasts` → `STATUS`, được đọc lên;
  - `spinner` và `shimmer` → `PROGRESS` không có giá trị, tên là "Loading" nếu không được đặt label;
  - `iconButton` → `BUTTON`, lấy tên từ tip của nó.
- Trong Lotuspad:
  - panel thư mục và Outline thành một `TREE` gồm các `TREE_ITEM` có level và trạng thái mở;
  - các tab trên thanh tiêu đề thành một `TAB_LIST`;
  - transcript thành một `LIST` các mục;
  - thanh trạng thái thành một `STATUS`;
  - activity bar thành một `TOOLBAR`.

**6. Thứ tự làm**

1. `Access`, `Role`, role suy ra, `AccessTree`, `Interaction.Read`, `Cmd.announce`, dump và các luật bên dưới. Tất cả
   chạy headless, làm được trên mọi máy. **Đã làm.**
2. Role trong kit và Lotuspad, kèm luật "có tên" chạy qua mọi màn hình của `Showcase`. **Đã làm.**
3. Cầu nối macOS. Kiểm tay bằng VoiceOver và Accessibility Inspector trên Mac. **Đã làm; còn phải kiểm tay.**
4. Chữ trong editor, ô nhập và terminal. **Đã làm; còn phải kiểm tay.**
5. Cầu nối Windows và Linux. Windows kiểm bằng Narrator. Linux kiểm với một session bus và `pyatspi` trong CI.
   **Đã làm; Linux đã kiểm trong CI, còn phải kiểm tay trên Windows.**
6. Thông báo trong Lotuspad: toast, một lượt agent vừa xong, một task lỗi. **Đã làm; còn phải kiểm với trình đọc.**

**Đóng gói thư viện**

- Ghim một bản phát hành của AccessKit C (lúc viết là 0.23.2).
- Một thư viện dùng chung cho mỗi nền tảng và CPU:
  - `.dylib` universal cho macOS;
  - `.so` x64 và arm64 cho Linux;
  - `.dll` x64 và arm64 cho Windows.
- Lấy từ các file binary của bản phát hành nếu có bản dùng chung. Nếu không, mỗi runner trong CI tự build từ tag đã ghim (Rust và CMake). Mỗi file được kiểm bằng SHA-256.
- Đóng gói cạnh thư viện của JWM trong mọi gói, và có mặt trong lần chạy train AOT.

## Bước 1 đã làm thế nào

- `lotus.api`: `Role`, `Access` (với `Checked` và `Politeness`), `Style.access`, `role` và `label`, và các hàm như thế
  trên `Node.Box`; `Cmd.announce(text)` và `Cmd.announce(text, how)`, một `Cmd.Leaf` mà `Loop` giữ lại thành một
  `Announcement` (chữ, mức khẩn và một số đếm) thay vì chạy.
- `lotus.core`: `AccessTree`, `AccessNode` (id, path, `Access` đã điền role và tên, khung, offset cuộn, vị trí trong tập,
  action, con) và `AccessAction` (`CLICK`, `FOCUS`, `SCROLL_INTO_VIEW`, `SHOW_CONTEXT_MENU`). `Interaction.Read` chạy
  chúng qua đúng đường của chuột và phím: message của lần nhấn, focus của Tab kèm vòng focus, phần cuộn tới mà Tab dùng,
  menu của chuột phải đặt ở giữa box.
- Id: `ROOT` là 1, `ANNOUNCER` là 2, box bắt đầu từ 16; box giữ id khi còn là node, bảng id dựng lại mỗi lần duyệt nên id
  của box đã mất bị bỏ.
- Announcer là một node `STATUS` có khung bằng 0, con cuối của gốc; mỗi thông báo mới là một instance node mới, nên vẫn
  được gửi khi nó nói giống thông báo trước.
- Headless: `Headless.access()` và `Headless.read(action, id)`.
- Luật: `AccessLawsTest` (`lotus-api`, monoid, và monoid của `Style` có `access` qua `Gen`) và `AccessTreeLawsTest`
  (`lotus-core`, mọi luật bên dưới không cần text run hay kit).

## Bước 2 đã làm thế nào

- **Quy tắc đặt tên** trong `AccessTree`:
  - Trong một role lấy tên từ nội dung, box nào tự nói một role khác `TEXT` là node riêng và không tính vào tên. Spinner
    của một tab là một `PROGRESS` "Loading" đứng cạnh tab, không thuộc tên của tab.
  - Một `DIALOG` không có label lấy tên từ `HEADING` đầu tiên của nó.
  - Một box bấm được mà nói `Role.NONE` không phải control: scrim, hay lớp của popover đóng lại khi bấm ra ngoài panel.
    Lớp đó vẫn che những gì nằm dưới.
- **Kit:**
  - `segment` là `RADIO` có `checked`, và `segmented` là `RADIO_GROUP`.
  - `toggle` là `SWITCH` có `checked`; `toggle(on, msg, label)` đặt tên cho nó.
  - `tab` là `TAB` có `selected`, và `sidebarItem` mang `selected`.
  - `spinner` là `PROGRESS` tên "Loading", và `shimmer` là `PROGRESS` lấy tên từ thứ nó hiện.
  - `menu` là `MENU`. Item của nó là `MENU_ITEM` với label, detail, disabled và checked. Header của nó là `HEADING`.
  - Lớp của `popover` là `NONE`.
  - `modal` là một `DIALOG` duy nhất: scrim và stack bên trong là `NONE`.
  - `toast` là `STATUS`, hoặc `ALERT` khi là lỗi. Nút đóng của nó tên "Dismiss".
  - `heading` là `HEADING`.
  - `input(value, hint, onChange, size, label)` đặt tên cho chính ô nhập.
  - `Node.Editor.label` đặt tên cho editor.
- **Lotuspad:**
  - Cột windowed của bảng thư mục là một `TREE` mang tên thư mục. Các dòng là `TREE_ITEM` có level tính từ 1, và thư
    mục có thêm `expanded`. Cột windowed cho mỗi dòng biết vị trí của nó trong toàn bộ các dòng.
  - Outline cũng là một `TREE` gồm các `TREE_ITEM` như vậy.
  - Các tab của editor ("Open files"), tab phiên ("Sessions") và tab file của agent ("Agent files") là `TAB_LIST`.
  - Activity bar là `TOOLBAR`.
  - Thanh trạng thái là `REGION` tên "Status bar", không phải `STATUS`. Nó chứa vị trí con trỏ, và một live region sẽ
    đọc lại vị trí đó sau mỗi phím.
  - Mọi editor đều có tên: tên file, nếu không thì "Message", "Commit message", "Comment", "New name", "Command" hoặc
    code của ngôn ngữ.
  - Settings đặt tên cho switch, ô nhập và nút tăng giảm theo tiêu đề của setting ("Increase Tab Size").
  - Command palette và bộ chọn theme là `DIALOG` mang tên của chúng, với một scrim `NONE`.
- **Luật:**
  - `AccessTreeLawsTest` sinh thêm box `NONE` và bỏ chúng ra khỏi tập control mong đợi.
  - Thêm `aDialogIsNamedByItsLabelElseItsFirstHeading` và `aNameLeavesOutWhatIsANodeOfItsOwn`.
  - `NamedLawTest` (`lotus-pad`) chạy luật "có tên" qua các màn hình của README (`Showcase.agent` và `Showcase.editor`,
    sáng và tối), editor cùng các panel, trang git và trang tìm kiếm, thanh tìm, quick open, một menu, palette và ba
    trang Settings. `aReaderWalksTheEditorAsItIsDrawn` kiểm cây thư mục, danh sách tab, các thanh và tên editor.
    `aMenuIsAMenuAndADialogIsOneDialog` kiểm menu, một dialog duy nhất, switch và radio.

## Bước 3 đã làm thế nào

- **Thư viện.** `lotus-desktop/native/build-accesskit.sh <file> [rust target]` build AccessKit C từ tag `0.23.2`, có
  kiểm commit của tag, bằng `cargo build --release --locked`, đã strip (khoảng 2 MB). Không lấy file binary của bản
  phát hành: build từ tag đã ghim chỉ cần Rust, cho cùng một mã nguồn trên mọi runner, và ra một file cho mỗi CPU.
  - `build-app.sh` build nó cho CPU của app vào `Contents/lib/libaccesskit.dylib`. Không có `cargo` thì app được
    build không có nó, và script nói ra điều đó.
  - CI build file `.so` cho Linux (cache theo hash của script) và chạy test của cầu nối với nó.
- **Chỗ tìm thư viện** (`AccessKit.places`): `-Dlotus.accesskit` hoặc `LOTUS_ACCESSKIT`, `java.library.path`, thư mục
  `lib` của Java đang chạy (app Mac), thư mục bên trên nó (`lib` của app jpackage), `~/.lotuspad/native`. Thiếu thư
  viện, thư viện không có adapter macOS, hoặc `-Dlotus.access=off` thì cửa sổ vẫn như trước; `Report` nói lý do một
  lần (`accessibility: off, …`).
- **`AccessUpdate`** (thuần): một `AccessTree` thành các node báo cho AccessKit, với mã của các enum C.
  - Một update đầy đủ (mọi node và thông tin của cây, toolkit "Lotus") khi trình đọc bắt đầu nghe; sau đó là các node
    của `AccessTree.changes` và focus.
  - Gốc là một `WINDOW` lấy tên từ tiêu đề cửa sổ.
  - Toạ độ: AccessKit cần pixel vật lý, tính từ góc trên bên trái cửa sổ xuống dưới, và transform của một node áp cho
    chính bounds của nó và mọi thứ bên dưới. Transform của gốc nhân theo scale của màn hình. Transform của một node
    đã cuộn dời nội dung theo offset của nó, và bounds của chính nó được dời ngược lại trước. Nhờ vậy một lần cuộn là
    một node trong update, và mọi node nằm đúng chỗ `AccessTree.screen` nói, nhân với scale.
- **`AccessKit`** (engine FFM, một cho cả tiến trình): ghi một `AccessUpdate` vào một `accesskit_tree_update`, đọc một
  `accesskit_action_request` (action ở byte 0, node ở byte 24 trong 80), và điều khiển subclassing adapter của macOS
  (`accesskit_macos_subclassing_adapter_for_window`, `…_update_if_active`, `…_update_view_focus_state`,
  `accesskit_macos_queued_events_raise`, `…_free`).
- **`AccessBridge`** (một cho mỗi cửa sổ, `AutoCloseable`): adapter trên content view của cửa sổ và ba native stub.
  - Callback kích hoạt dựng cả cây; sau mỗi frame đã vẽ `Host` gọi `update`, tốn một lời gọi native trả về ngay khi
    chưa có trình đọc nghe.
  - `Host` chỉ dựng cây mới khi instance frame đã layout, các vị trí cuộn, focus hay lời thông báo đổi, hoặc khi còn
    một lần cuộn đang chạy.
  - Callback action đọc request, giải phóng nó, rồi xếp `Interaction.Read` của node nó nêu vào UI thread
    (`App.runOnUIThread`). Một action không node nào có, hay một node đã mất, không làm gì.
  - Một callback ném lỗi thì được báo và trả về focus cuối, không bao giờ ném vào thư viện.
  - Cửa sổ được hay mất focus thì báo cho `update_view_focus_state`; `Host.close` giải phóng adapter.
  - `Host` tạo nó ngay sau cửa sổ, trước layer: adapter đổi class của content view, và dừng cả tiến trình nếu đã có
    thứ khác quan sát view đó (key-value observing). `Objc.reportsItsOwnClass` kiểm điều này trước, và một view đã bị
    quan sát thì tắt accessibility thay vì dừng.
- **JWM:** `WindowMac.getNSWindow()` (một native thêm vào `WindowMac.mm` của `lotus-jwm`). Thư viện JWM build trước
  thay đổi này ném `UnsatisfiedLinkError`, và accessibility tắt trong lần chạy đó.
- **Luật và test** (`lotus-desktop`):
  - `AccessUpdateLawsTest`: mỗi role có mã riêng và không role nào là `WINDOW`; mã action quay về đúng action; update
    đầy đủ có mỗi node một lần, với con là node có trong cây; cây không đổi thì không gửi gì, và một lần cuộn chỉ gửi
    scroll view; mọi node, đi qua transform của các tổ tiên, nằm đúng chỗ cây đặt nó tính bằng pixel vật lý (mọi scale
    từ 1 đến 3, sau các lần cuộn); trạng thái, vị trí trong tập và live region được mang theo.
  - `AccessKitNativeTest` (với thư viện thật): update thư viện giữ nêu mọi node, role, trạng thái, action và scale của
    gốc; một request được đọc ra đúng action và node.
  - `AccessBridgeTest`: các callback được gọi qua native stub như adapter gọi: không có gì trước khi có trình đọc, cả
    cây khi kích hoạt, rồi các update rỗng; một request click nhấn nút một lần; action khác và node lạ không làm gì;
    mọi request được giải phóng; đóng hai lần vẫn an toàn.
  - Cả hai bỏ qua khi không tìm thấy thư viện.
- **Chưa kiểm trên Mac.** Mới build và test trên Linux: adapter macOS, toạ độ VoiceOver tô, và native mới của JWM. Để
  kiểm trên Mac:
  1. `mvn -q install -DskipTests`, rồi `lotus-pad/packaging/macos/build-app.sh arm64 target/dist` (đã cài Rust), hoặc
     chạy từ bản build với `-Dlotus.accesskit=<file dylib>`.
  2. Bật VoiceOver (⌘F5). Đi bằng VO-→ qua các tab trên thanh tiêu đề, cây thư mục, editor và thanh trạng thái: mỗi
     thứ nói role và tên của nó, và khung của con trỏ VoiceOver nằm đúng lên thứ được vẽ (Retina và không Retina).
  3. VO-Space trên một nút thì nhấn nó, trên một dòng của cây thì mở file; VO-⇧M trên một dòng nên mở menu của nó.
  4. Cuộn panel thư mục: các khung đi theo.
  5. Accessibility Inspector: các con của cửa sổ, role và khung khớp với `Headless.access().dump()`.
  6. `~/Library/Logs/Lotuspad.log` không có dòng `accessibility:` nào.
- **Đo.** Không có gì trong `lotus-core` hay các view thay đổi, nên `LongBench` không đổi. Không có trình đọc thì một
  frame tốn một lời gọi native; có trình đọc thì mỗi frame thay đổi dựng cây một lần và gửi update cỡ phần đã đổi. Đo
  khi có trình đọc phải chờ có Mac.

## Bước 4 đã làm thế nào

- **Text run (`lotus.core`).** Node có chữ mang một `AccessText` (`AccessNode.text`) và một id cho mỗi run
  (`AccessNode.runs`):
  - `AccessText` giữ các run và vùng chọn dưới dạng offset trong toàn bộ chữ của box (`anchor`, `focus`; -1 là
    không có). Một `Run` là các ký tự của một hàng, hoặc tối đa 255 ký tự (`AccessText.RUN_LIMIT`, vì điểm đầu từ
    của AccessKit là một byte): nơi nó bắt đầu, chữ của nó, độ dài mỗi ký tự tính bằng char, x của caret và bề rộng
    tính từ mép trái run, các ký tự mở đầu một từ, và bounds như box được layout.
  - Một ký tự là một grapheme; grapheme dài hơn 63 char bị cắt theo code point (`AccessTexts.CHARACTER_LIMIT`), để
    độ dài UTF-8 vừa một byte của AccessKit.
  - Hàng nào kết thúc một dòng thì kết thúc bằng `\n`, một ký tự rộng 0.
  - Thứ box hiển thị do `AccessTexts` đọc, `Interaction.texts(state, measurer)` tạo ra: giá trị của ô nhập cùng caret
    và vùng chọn khi nó giữ focus, cuộn như khi vẽ; các hàng đang hiện của editor (ngắt dòng mềm và gập như khi vẽ,
    x lấy từ `Editors.caretX`); màn hình terminal tới dòng cuối hoặc dòng có con trỏ, ký tự rộng là hai ô, con trỏ là
    caret. Tối đa `TEXT_LIMIT` ký tự mỗi box.
  - `AccessTexts` so trạng thái các editor theo identity, nên một frame không đổi không dựng cây.
- **Id và tái dùng.** Id của run giữ theo box và điểm bắt đầu (`RunKey`). Run bằng run của cây trước thì là đúng
  instance đó, chữ bằng nhau thì là chữ của cây trước, nên gõ trên một dòng giữ nguyên các run phía trước.
  `AccessTree.run(id)`, `textPlace(run, character)` và `runPlace(node, offset)` đổi qua lại giữa chỗ trong run và
  offset.
- **Hành động với chữ.** Ô nhập và editor có `SET_TEXT_SELECTION`; cái nào nhận chữ thì có `REPLACE_SELECTED_TEXT`.
  `Interaction.Read` mang `Data`: `Select(anchor, focus)` đưa focus vào box như Tab rồi chọn như bàn phím (cả editor
  chỉ đọc); `Replace(text)` gõ như một lần commit. Trình đọc gõ vào editor chỉ đọc thì không đổi gì, như bàn phím.
- **Cầu nối (`lotus.desktop`).** `AccessUpdate` đẩy mỗi run thành một con `TEXT_RUN` sau các con khác của node: giá
  trị, bounds, độ dài UTF-8 của các ký tự, vị trí, bề rộng và điểm đầu từ, trái sang phải. `text_selection` của node
  gọi tên run và ký tự, và bị bỏ khi một đầu không nằm trong run nào. Node đổi chỉ đẩy các run không còn là instance
  cũ. `AccessKit.read` đọc cả data của request (chữ của một value, chép ra trước khi request được giải phóng, hoặc một
  vùng chọn), và `AccessBridge.read` đổi chỗ trong run của vùng chọn thành `Read.Select` trên chữ chứa cả hai đầu.
  `Host` dựng cây với texts và tính cả trạng thái editor lẫn phần sửa của ô nhập đang focus vào thứ làm cây mới.
- **Test.**
  - `AccessTextLawsTest` (core): mỗi run là chữ tại chỗ của nó, theo ký tự trọn vẹn; ký tự đứng chỗ caret được vẽ và
    vùng chọn là của editor; mọi ký tự tìm lại được qua offset; gõ trên một dòng giữ các run phía trước; trình đọc
    chọn và gõ như phím, cả trong ô nhập; terminal đọc màn hình và con trỏ; editor chỉ đọc chọn được nhưng không nhận
    chữ; cụm ký tự dài vẫn vừa một byte mỗi ký tự; frame không đổi không dựng cây mới.
  - `AccessTextUpdateLawsTest` (desktop): run nối sau các con của node với độ dài UTF-8; một lần sửa đẩy node và chỉ
    các run đã đổi; vùng chọn đọc từ chỗ trong run là vùng chọn của các offset ấy; request thiếu thứ nó cần thì không
    làm gì.
  - `AccessKitNativeTest`: chữ chính thư viện viết ra cho một update có các run, dữ liệu ký tự, vùng chọn và các
    hành động với chữ; value và vùng chọn của request được đọc đúng offset. `AccessBridgeTest`: trình đọc chọn theo
    run và gõ vào editor qua callback native, và update sau chỉ có dòng đã đổi.
- **Chưa kiểm trên Mac.** Để kiểm, sau các bước kiểm của bước 3:
  1. Trong editor, VO-→ đọc từng ký tự, VO-⌘→ (hoặc rotor) theo từ và dòng, và con trỏ nằm trên ký tự được vẽ.
  2. Gõ chữ thì caret của VoiceOver đi theo; ⇧→ được đọc là vùng chọn.
  3. Trong composer và một ô của Settings, giá trị được đọc và VO gõ vào được.
  4. Tab terminal đọc màn hình; con trỏ là caret.
  5. Accessibility Inspector: `AXSelectedTextRange` và `AXNumberOfCharacters` của vùng chữ khớp với editor.
- **Đo.** Không đường frame nào đổi: chữ chỉ được đọc khi dựng cây, mà host chỉ dựng khi có trình đọc nghe, nên
  `LongBench` không đổi. Có trình đọc thì cây đọc tối đa `TEXT_LIMIT` ký tự mỗi box, các hàng đang hiện của editor,
  và chỉ dựng lại khi frame, cuộn, focus hoặc trạng thái editor đổi.

## Bước 5 đã làm thế nào

- **Một cầu nối, ba adapter.** `AccessBridge.open(Target, …)` nhận một `Target`: `Mac(nsWindow)`, `Windows(hwnd)`
  hoặc `Unix()`. Phía sau là một `Adapter` (tạo, cập nhật, focus, vị trí, giải phóng) gọi các hàm của từng nền tảng,
  mà `AccessKit.macos()`, `windows()` và `unix()` tìm trong thư viện; thư viện thiếu hàm hệ này cần thì cửa sổ để
  nguyên như cũ và báo một lần.
  - **Windows:** `accesskit_windows_subclassing_adapter_new` trên `HWND` của cửa sổ, tạo trên thread UI trước khi
    cửa sổ hiện. `update_if_active` trả lại các sự kiện xếp hàng, `accesskit_windows_queued_events_raise` gửi chúng
    đi. UI Automation tự theo dõi focus của cửa sổ nên không có lời gọi focus.
  - **Linux:** `accesskit_unix_adapter_new` trên bus accessibility (AT-SPI), kèm callback tắt. `Host` báo cho nó
    vị trí cửa sổ trên màn hình (`set_root_window_bounds`, khung và vùng nội dung theo pixel màn hình) khi tạo, đổi
    cỡ hoặc di chuyển, vì AT-SPI trên X11 không tự thấy được; focus cửa sổ đi vào `update_window_focus_state`.
- **HWND.** Thư viện Windows của JWM không có getter. Ngay sau khi tạo cửa sổ, `Win32.newWindow()` liệt kê các cửa
  sổ của thread UI qua `user32` (`EnumThreadWindows`, `GetClassNameW`, `IsWindowVisible`, `GetPropW`) và lấy cửa sổ
  thuộc class `JWM_WINDOW` của JWM có thuộc tính `JWM` đúng bằng con trỏ của chính cửa sổ Java (`Native._ptr`, mà JWM
  đặt vào đó bằng `SetPropW`), nếu không thì cửa sổ ẩn duy nhất của class đó có mang thuộc tính (cửa sổ helper ẩn của
  chính JWM, cùng class trên cùng thread, không mang, và việc đếm cả nó từng cho ra hai cửa sổ nên không có câu trả
  lời, khiến cầu nối và khung tự vẽ trên Windows không bao giờ được tạo); không có hoặc có nhiều thì không trả lời chứ không trả lời sai, và tắt
  accessibility cho cửa sổ đó (`accessibility: off, the window's HWND was not found`). Việc chọn là hàm thuần
  `Win32.pick`.
- **Thread.** AT-SPI gọi mọi callback trên thread riêng của nó. Cầu nối không bao giờ dựng cây ở đó:
  - Kích hoạt ngoài thread UI thì không trả cây nào, và xếp `begin` lên thread UI (`App.runOnUIThread`): nó quên
    những gì đã gửi rồi gọi `update`; adapter thấy chưa có cây thì hỏi lại factory từ thread UI, nơi dựng cả cây.
  - Callback tắt xếp hàng việc quên những gì đã gửi, nên lần kích hoạt sau lại nhận cả cây.
  - Cây gửi gần nhất nằm trong một field `volatile`; một action đọc nó một lần rồi xếp `Interaction.Read` của nó.
  - macOS (AppKit) và Windows gọi kích hoạt trên thread UI, nên cây được dựng ngay như bước 3.
- **Đóng gói.** `app-image.sh` build thư viện vào `lib` của runtime trong bản Linux và Windows (AppImage và zip),
  nơi `AccessKit.places` tìm; không có `cargo` thì gói được làm không kèm nó và báo ra.
- **AccessKit 0.23 trên Linux chưa hỗ trợ:** gõ chữ qua `EditableText` của AT-SPI ("editing operation is not
  supported"). Orca đọc, di caret và chọn chữ được (`Text.setSelection` chạy); gõ chữ vẫn đi từ bàn phím.
- **Test.**
  - `AtSpiBridgeTest` (AT-SPI thật): mở cầu nối trên một app headless có hai nút và một ô nhập, rồi một script
    Python đọc nó qua `pyatspi` như Orca: tìm app theo tiêu đề cửa sổ, đi qua cây (`frame "Lotus test"`,
    `push button "Save"`, `push button "Open"`, `entry "Name"` kèm chữ của nó), bấm Save qua interface `Action`, và
    chọn năm ký tự đầu của ô qua interface `Text`. State của app ghi nhận lần bấm, và vùng chọn của ô là 0 đến 5.
    Test bỏ qua khi không có thư viện, session bus, hoặc một Python import được `pyatspi`. CI cài `at-spi2-core`,
    `python3-pyatspi` và `gir1.2-atspi-2.0`, rồi chạy `mvn verify` dưới `dbus-run-session`.
  - `AccessBridgeTest`: adapter hỏi từ thread riêng thì không nhận cây ở đó, mà nhận cả cây từ thread UI; sau khi
    tắt, lần kích hoạt sau lại nhận cả cây.
  - `Win32LawsTest`: cửa sổ được chọn là cửa sổ JWM ẩn duy nhất của thread, hoặc không có, không bao giờ là cửa sổ helper của JWM.
- **Chưa kiểm trên Windows.** Mới build và test trên Linux: adapter Windows, cách tìm HWND, và tọa độ dưới Narrator.
  Để kiểm trên Windows:
  1. `mvn -q install -DskipTests`, rồi `lotus-pad/packaging/windows/build-windows.sh target/dist` trong Git Bash có
     cài Rust, hoặc chạy từ bản build với `-Dlotus.accesskit=<accesskit.dll>`.
  2. Bật Narrator (Ctrl+Win+Enter). Đi bằng Caps Lock+→ qua các tab trên thanh tiêu đề, cây thư mục, editor và
     thanh trạng thái: mỗi thứ đọc role và tên, và khung của Narrator nằm trên đúng chỗ được vẽ (ở tỉ lệ 100% và
     150%).
  3. Caps Lock+Enter trên một nút thì bấm nút; trên một hàng của cây thì mở file.
  4. Trong editor, Narrator đọc theo ký tự, từ và dòng (Caps Lock+←/→, kèm Ctrl), và đi theo caret.
  5. Accessibility Insights for Windows: cây UIA của cửa sổ khớp với `Headless.access().dump()`.
  6. Log không có dòng `accessibility:`.
- **Linux bằng tay (tùy chọn, ngoài CI):** chạy Lotuspad trong một phiên desktop có bật Orca (`orca`, hoặc
  Super+Alt+S trên GNOME); Orca đọc các tab, cây, nút và các dòng của editor, và Accerciser hiện cùng cây đó.
- **Đo.** Không đường frame nào đổi: host Windows và Linux làm như host macOS ở bước 3, một lời gọi native mỗi frame
  vẽ ra khi không có trình đọc nghe, nên `LongBench` không đổi. Di chuyển hay đổi cỡ cửa sổ trên X11 thêm một lời gọi
  native.

## Bước 6 đã làm thế nào

- **Toast** (`Toasts.said`): mỗi thông báo được đọc khi nó hiện (`show`, `pin`, và một `replace` kết thúc một thông
  báo ghim): tiêu đề, rồi nội dung, nối bằng dấu chấm trừ khi tiêu đề đã kết thúc bằng dấu câu. Lỗi là `ASSERTIVE`,
  mọi loại khác là `POLITE`. Các lần cập nhật tại chỗ của một thông báo ghim (tiến độ tải xuống) không đọc gì, và
  đóng một thông báo cũng không đọc gì. Thẻ vẫn là `STATUS` hoặc `ALERT` không có `live`, nên không gì bị đọc hai
  lần.
- **Agent** (`Harness.said`): một session không đang hiện đã báo việc nó xong qua một thông báo (`Harness.told`,
  mục Notify trong Settings), và thông báo đó được đọc. Session đang hiện thì không có thông báo, nên cửa sổ đọc
  "The agent finished.", đọc ngay "The agent stopped: …" khi lượt đó lỗi (trong lúc chạy hoặc ngoài nó), hoặc
  "The agent needs an answer." khi nó dừng lại để hỏi. Một lượt người dùng tự dừng thì không đọc gì.
- **Lệnh** (`Terminals.said`): tab của một lệnh (task, lệnh của nút chạy, dòng cài đặt) đọc tên và cách nó kết thúc
  khi nó kết thúc, "make: build, exited with code 2". Lỗi hoặc lệnh không chạy được là `ASSERTIVE`; lệnh kết thúc
  tốt hoặc bị dừng là `POLITE`. Tab của shell không đọc gì.
- **Một vùng live.** Tất cả đi qua `Cmd.announce` và announcer của cửa sổ (bước 1). Hai lần đọc trong một lần cập
  nhật thì còn lần sau, và đọc lại đúng những chữ ấy vẫn được đọc lại.
- **Test.** `AnnounceLawsTest`: một thông báo đọc tiêu đề rồi nội dung, lỗi thì đọc ngay; hiện, ghim và kết thúc đều
  đọc thông báo, còn cập nhật một thông báo ghim thì không đọc gì; một lệnh kết thúc đọc tên và cách kết thúc, đọc
  ngay khi lỗi. `TasksTest.aTaskThatFailsIsSaidAtOnceAndOneThatEndsWellPolitely` và
  `HarnessTest.theShownSessionsTurnIsSaidWhenItEnds` đọc announcer trong `Headless.access()`.
- **Chưa kiểm với trình đọc.** Trên Mac với VoiceOver, trên Windows với Narrator và trên Linux với Orca: toast được
  đọc mà focus không di chuyển, lỗi chen vào ngay, việc một lượt và một task kết thúc được đọc một lần.
- **Đo.** Không đường frame nào đổi: một lần đọc là một leaf mà `Loop` giữ, và announcer là một node, chỉ dựng lại
  khi có gì được đọc. `LongBench` không đổi.

## Luật (mỗi luật là một property jqwik, chạy headless)

- **Có tên:**
  - Mọi box mà chuột hay phím tác động được đều có role và một tên không rỗng.
  - Luật chạy qua các cây kit sinh ngẫu nhiên và mọi màn hình của `Showcase`, như `HoverLawTest` làm với hover.
- **Focus khớp:** focus của cây luôn là `NodeId` đang được focus trong `Interaction`.
- **Một cách cư xử:** `Interaction.Read(CLICK, id)` gửi đúng các message mà một lần nhấn chuột vào giữa box đó gửi. Focus, mở và các action về chữ cũng khớp với phím tương ứng theo cùng cách.
- **Khung khớp:** khung của mỗi node là hình chữ nhật của box trên màn hình (`Measured.screen`), tính cả cuộn.
- **Dùng lại:**
  - Cùng `Measured` và cùng trạng thái cho ra cùng instance cây.
  - Bản cập nhật sau một thay đổi chỉ chứa các node đã đổi.
  - Một lần cuộn chỉ đổi node đang cuộn.
- **Ẩn:** cây không chứa gì nằm dưới một lớp modal, không có ghost và không có box `Role.NONE`.
- **Tập:** vị trí và kích thước tập của một con windowed là chỉ số của nó và số con của cột.
- **Chữ:**
  - Ghép các ký tự của một text run lại thì được chữ của dòng đó.
  - Vị trí các ký tự là vị trí caret mà bộ đo chữ trả về.
  - Vùng chọn khớp với vùng chọn của editor.
- **Monoid:** phép ghép `Access` có tính kết hợp, có phần tử đơn vị `empty()`, và bên phải thắng theo từng trường.

## Đo trước và sau

- `LongBench` và `FrameBench` khi không có trình đọc phải ra đúng các số như bây giờ; không dựng gì là một phần của quyết định.
- Khi ép bật trình đọc (`-Dlotus.access=on`, một adapter giả), phần việc cây trong mỗi frame được đo ở 500 và 2.000 mục. Nó phải giữ phẳng theo độ dài phiên: một lượt đi cho mỗi `Measured` mới, và một bản cập nhật cỡ bằng phần đã đổi.
- Các số ghi vào `stability.md` ở cả hai thứ tiếng.

## Hệ quả

- Mỗi control mới ghi role và trạng thái ngay khi viết. Handler nhấn mà không có tên thì luật sẽ báo lỗi, nên kit không thể thêm một control mà trình đọc không thấy.
- `lotus.desktop` có thêm một thư viện native cho mỗi nền tảng. Nạp lỗi thì chỉ mất tính năng này.
- `AccessTree.dump()` (`Headless.access().dump()`) viết cây mỗi node một dòng, thụt lề: `button "Save" checked=on
  3/12 focused`. Agent và test đọc được đúng những gì trình đọc màn hình sẽ đọc. `Headless.dump` giữ nguyên.
- `lotus.platform` không còn cần cho accessibility. Dòng của nó trong `CLAUDE.md` chỉ giữ phần còn lại.

## Câu hỏi còn mở

- Bước 4 chỉ gửi các hàng đang hiện của editor. VoiceOver đi theo dòng có cần một vùng rộng hơn quanh chúng không
  (tới mép nó xin cuộn, mà `SCROLL_INTO_VIEW` không lo cho chữ) sẽ quyết trên Mac.
