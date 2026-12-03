# Theme VS Code làm giao diện cho Lotus

> Bản đọc tiếng Anh: [vscode-themes.md](vscode-themes.md). Sửa một bên thì sửa bên kia trong cùng commit.

Quyết định (2026-12-03): Lotuspad vẽ bằng chính theme mặc định của VS Code, **Light Modern** và **Dark Modern**, vì giao diện
Auvyx (xám zinc) khó đọc: xám nhạt trên nền trắng, chữ phụ gần mức 4,5:1 trên màu xám của cửa sổ, và code chỉ có ba màu.
Giao diện Auvyx vẫn còn như một lựa chọn, tên là **Lotus**.

## Có gì đóng gói sẵn

`lotus.kit.Look` ghép các token mà kit dùng để vẽ (`Theme`) với màu của code (`SyntaxTheme`). `Look.bundled()` liệt kê theo thứ
tự của bộ chọn: Light Modern, Dark Modern, Light+, Dark+, Lotus Light, Lotus Dark. Bốn theme VS Code là các file nguyên bản của
`microsoft/vscode`, `extensions/theme-defaults/themes/` (MIT; giấy phép nằm trong `lotus-kit/NOTICE`): `light_modern.json`
include `light_plus.json`, file này include `light_vs.json`; các theme tối cũng vậy. Chúng nằm trong
`lotus-kit/src/main/resources/lotus/kit/themes/`.

`lotus.kit.VsTheme.parse(file, fallbackName, files)` là bộ đọc thuần: JSON có chú thích và dấu phẩy thừa, `include` được theo
qua `files` (nội dung của một đường dẫn tương đối, hoặc không có gì), `colors` của file cha bị `colors` của file con ghi đè và
`tokenColors` của cha đứng trước, `tokenColors` cho dưới dạng đường dẫn cũng được đọc từ file, loại theme (`type`, nếu không có
thì suy từ độ sáng của nền editor). File không đọc được là một lỗi nêu tên file; include lồng tối đa 8 cấp. `Themes.read` của
Lotuspad là lớp vỏ: đọc file và những file nó include (nằm trong thư mục của chính file, mỗi file tối đa 4 MB) từ một lệnh.

## Mặc định và lựa chọn

`Prefs.theme` là một `ThemeChoice`: `Auto` (mặc định), `Bundled(id)` hoặc `Imported(file)`. `Auto` là Light Modern hoặc Dark
Modern, theo giao diện (System, Light hoặc Dark; System là của máy chủ, như trước). Một look đóng gói sẵn là chính look đó
bất kể giao diện. File nhập vào được đọc khi chọn và mỗi lần khởi động (`Settings.loadTheme`), áp dụng cả màu cửa sổ lẫn màu
cú pháp, và là Modern cho đến khi đọc xong; nếu không đọc được thì có thông báo. Chọn một look sẽ bỏ file cú pháp mở bằng
⇧⌘T, để code theo look. Font workbench và cỡ chữ là của người dùng và áp dụng cho mọi look (`Look.with(fonts, scale)`). Lưu
dưới dạng `theme=auto | light-modern | … | file:/path.json`.

## Ánh xạ

`VsTheme.theme()` lấy, cho mỗi token, khóa đầu tiên mà theme có đặt; khóa nào theme không đặt thì lấy từ giá trị mặc định của
chính VS Code cho loại theme đó (`VsDefaults`: giá trị sáng hoặc tối của colorRegistry và các phần workbench), nên theme nào
cũng cho đủ mọi token, dù nó nói rất ít. Bo góc, khoảng cách và font vẫn là của Lotuspad. Màu có alpha được chồng lên nền
trang (màu xám của cửa sổ cũng chồng lên nền trang), nên các bề mặt đều đặc.

| Token | Khóa VS Code, khóa nào có trước thì thắng |
|---|---|
| `background` (cũng là nền trang của editor) | `editor.background` |
| `foreground`, `cardForeground`, `accentForeground` | `editor.foreground`, `foreground` |
| `muted` (màu xám của cửa sổ) | `sideBar.background`, `titleBar.activeBackground`, `activityBar.background` |
| `card` (thẻ, menu, popover) | `editorWidget.background`, `menu.background`, `dropdown.background` |
| `mutedForeground` | `descriptionForeground` trừ khi nó bằng màu chữ (của Light Modern thì bằng), khi đó `tab.inactiveForeground`, `activityBar.inactiveForeground`; được chỉnh cho đọc được |
| `accent` | `list.hoverBackground` |
| `primary`, `primaryForeground` | `button.background`, `button.foreground` |
| `secondary`, `secondaryForeground` | `button.secondaryBackground` và `button.secondaryForeground`; khi màu nền đó trong suốt (của Dark Modern là `#00000000`) thì `badge.background` và `badge.foreground` |
| `border` | `panel.border`, `editorGroup.border`, `sideBar.border` |
| `input`, `fieldBorder` | `input.border`, `dropdown.border`, `checkbox.border` |
| `fieldBackground` | `input.background`, `dropdown.background` |
| `ring` | `focusBorder` |
| `selected`, `selectedForeground` (tab, hàng hoặc trang hiện tại) | `tab.selectedBackground`, `modernActivityBarItem.activeBackground`, `list.inactiveSelectionBackground`, `tab.activeBackground`; `tab.selectedForeground`, `tab.activeForeground` |
| `statusBar` | `statusBar.background`, nhưng là màu xám của cửa sổ khi chữ không đọc được trên đó (thanh trạng thái của Dark+ màu xanh, dành cho chữ trắng) |
| `success` | `gitDecoration.addedResourceForeground`, `editorGutter.addedBackground`, `terminal.ansiGreen`; được chỉnh cho đọc được |
| `warning` | `editorWarning.foreground`, `list.warningForeground`, `terminal.ansiYellow`; được chỉnh cho đọc được |
| `destructive` | `editorError.foreground`, `errorForeground`, `terminal.ansiRed`; được chỉnh cho đọc được |
| `info` | `editorInfo.foreground`, `textLink.foreground`, `terminal.ansiBlue`; được chỉnh cho đọc được |

Màu riêng của editor đi vào `SyntaxTheme` của look (điền từ cùng các khóa và giá trị mặc định): chữ (`editor.foreground`),
nền trang (`editor.background`), vùng chọn (`editor.selectionBackground`), đường kẻ thụt lề
(`editorIndentGuide.background1`) và số dòng (`editorLineNumber.foreground`), với `tokenColors` của theme làm các luật theo scope.

"Được chỉnh cho đọc được" là `Colors.readable(ink, foreground, page, card)`: màu dịch về phía màu chữ theo từng một phần hai
mươi, vừa đủ để giữ 4,5:1 trên nền trang và trên thẻ, hoặc dịch hết. Màu xanh ở lề và đỏ báo lỗi được làm cho một thanh hay
một nét, không phải cho chữ nhỏ; thiếu bước này thì màu git trong khung thư mục và số `+1 −1` sẽ khó đọc (`#2EA043` của Light
Modern thành `#337D40`). Màu chữ, nút và vùng chọn của chính theme thì không bao giờ bị chỉnh.

Màu hover và nhấn không đến từ theme: `Kit.hover()` và `pressed()` là các lớp phủ của màu chữ (đen hoặc trắng có alpha) như
trước, nên hiện ra trên nền trang, trên thẻ và trên màu xám của cửa sổ với mọi theme. Các trạng thái nổi (`hoverShown`,
`pressedShown`) là những lớp phủ đó chồng lên màu `selected` của theme.

Chưa theme hóa: minimap, thanh cuộn, con trỏ và dòng hiện tại do `lotus.render` vẽ từ `RenderOptions` (chữ, nền và vòng
focus, cũng là màu vùng chọn), thứ mà máy chủ cố định khi mở cửa sổ; Lotuspad mở cửa sổ bằng màu của look đã lưu lần trước,
nên vùng chọn và vòng focus khớp lúc khởi động và giữ màu đó khi đổi sang look khác. Bảng màu ANSI của terminal là của VS
Code cho nền sáng hoặc tối.

## Các luật

Được kiểm thử trên mọi look đóng gói sẵn (`VsThemeLawsTest`, `ThemeTest`, `HoverLawsTest`, `ButtonLawsTest`, `HoverLawTest`):

- mọi token đều được đặt, và look tối đúng khi nền trang của nó tối;
- chữ giữ 4,5:1 trên nền của nó: foreground trên trang, chữ thẻ trên thẻ, chữ phụ trên trang, thẻ, màu xám và thanh trạng thái,
  chữ primary trên primary, chữ secondary trên secondary, chữ accent trên accent, chữ selected trên selected, và success,
  warning, error, info trên trang; các look đóng gói không có ngoại lệ nào;
- ánh xạ là toàn phần: bất kỳ tập khóa nào, từ không có đến bốn mươi khóa ngẫu nhiên với màu và alpha ngẫu nhiên, đều cho
  một theme có bề mặt đặc, và các màu ý nghĩa đọc được khi màu chữ đọc được (`readable` không bao giờ dịch một màu đã đọc
  được, và đọc được tốt bằng đích của nó, tối đa 4,5:1);
- include gộp từ cha trước nên con thắng; include thiếu hoặc lặp vòng là một lỗi;
- hover, nhấn và hover của trạng thái nổi là những bước nhìn thấy được trên trang, thẻ và màu xám, với mọi look; mọi điều
  khiển bấm được trong Lotuspad đều có hover nhìn thấy trong mọi look, kể cả Settings và danh sách theme của nó;
- lựa chọn đã lưu đọc lại đúng như đã ghi, và một phép quét mã nguồn (`NoColourLiteralsTest`) không thấy màu nào được gọi tên
  trong kit hay trong view ngoài `Theme`, `VsTheme`, `VsDefaults`, bảng màu terminal và các dấu loại của lexer.

## Độ tương phản đã đo

Tỉ số tương phản WCAG 2 của mọi cặp mà các luật kiểm, theo từng look đóng gói sẵn (chữ phải đạt 4,5). Sát nhất là chữ primary
trên primary của Dark Modern (trắng trên `#0078D4`, 4,53, chính là nút của VS Code) và của Light+ (trắng trên `#007ACC`, 4,51).

| Pair | Light Modern | Dark Modern | Light+ | Dark+ | Lotus Light | Lotus Dark |
|---|---|---|---|---|---|---|
| foreground on background | 11.20 | 10.26 | 21.00 | 11.25 | 19.90 | 18.97 |
| card text on card | 10.55 | 10.15 | 18.93 | 10.33 | 19.90 | 18.36 |
| muted text on background | 6.19 | 6.08 | 6.19 | 6.85 | 5.28 | 5.73 |
| muted text on card | 5.83 | 6.01 | 5.58 | 6.29 | 5.28 | 5.55 |
| muted text on muted | 5.83 | 6.55 | 5.58 | 6.29 | 4.80 | 5.19 |
| primary text on primary | 6.31 | 4.53 | 4.51 | 6.40 | 17.72 | 16.97 |
| secondary text on secondary | 8.89 | 5.83 | 5.49 | 10.92 | 16.44 | 14.50 |
| accent text on accent | 10.01 | 8.64 | 17.14 | 9.36 | 18.10 | 17.18 |
| success on background | 5.06 | 4.89 | 5.29 | 7.27 | 4.95 | 11.13 |
| warning on background | 5.10 | 7.14 | 5.16 | 7.22 | 5.03 | 11.49 |
| destructive on background | 4.91 | 4.92 | 5.15 | 4.96 | 4.77 | 6.85 |
| info on background | 6.31 | 6.65 | 5.30 | 5.43 | 6.83 | 7.51 |
| selected text on selected | 10.16 | 11.82 | 10.16 | 11.82 | 14.38 | 12.83 |
| muted text on status bar | 5.83 | 6.55 | 5.58 | 6.29 | 5.01 | 5.47 |
