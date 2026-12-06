# 73. Accessibility

> Bản đọc tiếng Việt của [0073-accessibility.md](0073-accessibility.md). Sửa bản này thì sửa bản kia trong cùng commit.

- **Ngày:** 2026-12-05
- **Trạng thái:** Chấp nhận. Bước 1 đã làm (2026-12-05), bước 2 đã làm (2026-12-06); bước 3 đến 6 làm sau.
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
3. Cầu nối macOS. Kiểm tay bằng VoiceOver và Accessibility Inspector trên Mac.
4. Chữ trong editor, ô nhập và terminal.
5. Cầu nối Windows và Linux. Windows kiểm bằng Narrator. Linux kiểm dưới Xvfb với một session bus và `pyatspi` trong CI.
6. Thông báo trong Lotuspad: toast, một lượt agent vừa xong, một task lỗi.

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

- Bản AccessKit C đã ghim phát hành những file binary nào: dùng chung hay tĩnh, cho CPU nào. Câu trả lời quyết định việc lấy sẵn hay tự build trong CI.
- Lấy HWND mà thư viện Windows của JWM tạo ra bằng cách nào: qua `user32` theo thread của cửa sổ, hay thêm một getter nhỏ vào `lotus-jwm` cho cả Windows.
- Chỉ gửi các dòng đang hiện của editor, hay một vùng rộng hơn quanh chúng. Cách VoiceOver đi theo dòng sẽ quyết định, thử trên Mac.
