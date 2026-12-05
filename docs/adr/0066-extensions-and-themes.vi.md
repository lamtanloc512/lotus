# 66. Extension và theme màu

> Bản đọc tiếng Việt của [0066-extensions-and-themes.md](0066-extensions-and-themes.md). Sửa cả hai trong cùng một commit.

- **Ngày:** 2026-12-05
- **Trạng thái:** Chấp nhận
- **Bối cảnh:** Muốn có một giao diện ngoài các giao diện đi kèm thì phải nhập từng tệp theme của VS Code một. Hàng nghìn theme màu đã được phát hành dưới dạng extension của VS Code, nhiều cái nằm trên Open VSX, một registry mở. Lotuspad cần một cách để cài chúng, giữ chúng, cho xem chúng trông thế nào trước khi cài, và chuyển qua lại nhanh. Extension của editor (ngôn ngữ, grammar, code chạy được) tạm thời nằm ngoài phạm vi.

## Quyết định

**Extension là gì.** `ExtensionManifest` đọc hai dạng manifest:

- `package.json` của một extension VS Code, trong đó `publisher.name` tạo nên id của nó;
- `lotus-extension.json` của riêng Lotuspad, thêm `lotus`, khoảng phiên bản `ExtensionManifest.API` mà nó được viết cho.

Cả hai đều nêu những gì chúng cung cấp trong `contributes.themes`, với các key của VS Code, nên một tệp theme dùng được cho cả hai. Việc đọc là hàm thuần. Nó nêu mọi lỗi cùng một lúc, không bao giờ ném exception, và từ chối mọi đường dẫn đi ra ngoài thư mục của extension. Một manifest dài tối đa 1 MB. Chỉ theme màu được dùng. Icon theme và mọi thứ khác mà extension cung cấp đều bị bỏ qua. `Semver` sắp xếp các phiên bản và đọc các khoảng (`^1.0.0`, `>=1.2`).

**Nơi lưu.** Extension của người dùng nằm trong `~/.lotuspad/extensions` (`Extensions.Folder`):

- Mỗi extension một thư mục, đặt tên `id-version`, và `extensions.json` nằm cạnh chúng (`ExtensionIndex`: id, phiên bản, thư mục của từng cái, đang bật hay không, và nguồn gốc: một tệp hoặc thư mục người dùng chọn, hay Open VSX).
- Một lần cài nhận `.vsix`, `.lotusext` (một tệp zip của thư mục extension) hoặc một thư mục. Nó được giải nén vào một thư mục staging, trong giới hạn 256 MB và 20.000 entry. Manifest được đọc và kiểm tra tại đó, rồi thư mục được chuyển vào chỗ của nó và index được ghi. Một lần cài thất bại không động tới những gì đã có. Cài lại một id sẽ thay thế nó, và bản mới được bật.
- Gỡ cài đặt xoá thư mục và entry.
- Một theme được đọc bằng `VsTheme` thành `Look` khi nó được bật, không bao giờ trong một view.
- `ThemeChoice.Installed(id, label)` gọi tên một theme đã cài trong settings là `ext:<id>:<label>`. Nó được đọc lại khi khởi động; nếu extension của nó không còn, giao diện quay về Modern kèm một thông báo.

**Settings, Appearance.**

- Danh sách Theme hiện các theme đã cài cạnh các theme đi kèm, mỗi cái có preview của nó.
- Một khối Extensions liệt kê những gì đã cài, kèm Remove. Nó có Install Extension… (một `.vsix` hoặc `.lotusext`) và Install from Folder….
- Cài đặt sẽ bật theme đầu tiên của package và báo điều đó bằng một notification.
- Danh sách đã cài (`Settings.Shelf`) được đọc ngoài luồng UI khi trang mở ra.

**Open VSX (`Gallery`).** Find Themes on Open VSX… mở một ô tìm kiếm trên `https://open-vsx.org`, nhiều lượt tải nhất xếp trước:

- **Tìm kiếm.** Gõ phải dừng 350 ms rồi mới chạy, và câu trả lời của một lần tìm cũ hơn bị bỏ (`Browse.attempt`). Danh mục Themes của Open VSX cũng chứa icon theme và các extension khác, và tìm kiếm của nó không cho biết cái nào là cái nào. Vì vậy `package.json` của mọi kết quả được đọc cùng lúc, mỗi cái trên một virtual thread riêng, và chỉ những cái cung cấp theme màu mới được liệt kê. Những gì mỗi phiên bản cung cấp được nhớ lại (`OpenVsx.Known`, 512 phiên bản, cái ít được hỏi gần đây nhất bị quên), nên tìm lại chỉ tốn một request. Một manifest không lấy được vẫn giữ kết quả của nó, nên một câu trả lời chậm không làm mất gì.
- **Chi tiết.** Bấm vào một kết quả mở chi tiết của nó: publisher, phiên bản, lượt tải, huy hiệu đã xác minh, ngày, kích thước, giấy phép, tag và README (Markdown, tối đa 400 dòng). Mỗi theme của nó được vẽ thành một mẫu editor nhỏ, đọc từ package trong một thư mục tạm được xoá sau đó. Bấm vào một mẫu sẽ cài package với theme đó được bật.
- **Cài đặt.** Trước khi tải, `package.json` của package phải nêu một theme màu. Việc tải dừng khi vượt 64 MB, và SHA-256 của nó phải khớp với giá trị registry công bố. README chỉ được lấy từ chính host của registry qua HTTPS. Liên kết repository chỉ hiện khi nó là HTTPS.

**Select Color Theme (`ThemePicker`, ⌘K ⌘T, Ctrl+K Ctrl+T).** Một picker phủ lên cửa sổ liệt kê Follow system, các giao diện đi kèm, các theme đã cài và giao diện nhập từ tệp đang dùng. Gõ sẽ lọc theo tên, rồi theo dòng mô tả của mỗi theme.

- Hàng được chọn được áp dụng ngay, nên ↑ ↓ và việc gõ cho xem trước trên toàn cửa sổ mà không lưu.
- Enter hoặc một cú bấm giữ nó lại và lưu settings.
- Escape hoặc bấm ra ngoài đặt lại theme, appearance, giao diện nhập và màu cú pháp của tab đã dùng trước đó.
- Nó cũng có trong command palette. Nó không có mục menu, vì menu bar chỉ bấm các phím một nhịp.
- Use Tab's Theme for Syntax Colours, vốn có phím đó, chạy từ palette.

Các luật:

- `ExtensionManifestLawsTest`: đọc một manifest đã render thì trả lại chính nó; mọi đường dẫn nằm trong thư mục; việc đọc không bao giờ ném exception.
- `ExtensionIndexLawsTest`: render rồi parse là phép đồng nhất; mỗi id một entry, đã sắp xếp; thêm rồi bỏ một id cũng là bỏ nó.
- `SemverLawsTest`: parse text của một phiên bản trả lại chính nó; thứ tự là toàn phần và khớp với `equals`; một khoảng parse được từ text của nó; `^v` và `>=v` chấp nhận `v`.
- `GalleryTest`: đọc một câu trả lời hay chi tiết không bao giờ ném exception; các câu trả lời đã biết nằm trong giới hạn; một lần tìm bỏ các extension không có theme màu; một lần tải có digest khác, hoặc không cho theme màu nào, hoặc quá lớn thì bị từ chối.
- `ThemePickerTest`: mở rồi Escape để settings, giao diện nhập và màu cú pháp như cũ và không lưu gì; Enter lưu hàng đã chọn.

Test headless: `ExtensionsTest`, `ExtensionThemesTest`, `ThemesTest`.
