# 58. Cài đặt

> Bản tiếng Anh: [0058-settings.md](0058-settings.md). Đổi bản này thì đổi bản kia trong cùng commit.

- **Ngày:** 2026-12-04
- **Trạng thái:** Đã chấp nhận

## Bối cảnh

Lotuspad có khoảng 25 cài đặt trên năm trang vẽ tay, lưu trong `settings.properties`; mỗi cài đặt mới cần một trường
trong `Prefs`, một hàng trong `SettingsView`, một message và một nhánh trong `Settings.update`. Zed có vài trăm cài đặt
trên mười lăm trang, trong một `settings.json` mà file riêng của project ghi đè.

## Quyết định

**Cài đặt là dữ liệu.** Một `Setting` gồm key (key JSON của Zed khi Zed có cài đặt đó), trang (`Settings.Section`),
tiêu đề nhóm, tên, một dòng nói nó làm gì, kiểu điều khiển (`Toggle`, `Choice`, `Number`, `Decimal`, `Text`, `Text`
dạng danh sách), giá trị mặc định và hàm đọc, ghi thuần trên `Prefs`. `SettingsCatalog.ALL` gom chúng theo thứ tự trang
từ mỗi lớp của một vùng: `EditorSettings`, `TerminalSettings`, `WorkbenchSettings`, `GitAiSettings`, cộng các cài đặt
giữ trường riêng trong `Prefs` (`typed`). Phần còn lại nằm trong `Options`, một map trong `Prefs` gồm giá trị của người
dùng và của project đang mở; giá trị luôn là giá trị cài đặt cho phép (`Setting.normal`), của project thắng của người
dùng, của người dùng thắng mặc định. Code đọc bằng `prefs.options().bool(key)`, `integer`, `number`, `text`, `choice`.
Cài đặt không làm gì thì không được thêm.

**Hộp thoại vẽ từ danh mục.** Các trang của Zed, theo thứ tự của Zed: General, Appearance, Keymap, Editor, Languages &
Tools, Search & Files, Window & Layout, Panels, Terminal, Version Control, AI, Agent. Một trang hiện trước những gì được
đặt theo cách khác (theme, nhà cung cấp model, language server, lệnh được phép, phím tắt), rồi các cài đặt dưới tiêu đề
nhóm. Ô tìm kiếm trên danh sách trang liệt kê mọi cài đặt mà tên, dòng mô tả, key, nhóm hoặc trang chứa từng từ. Công
tắc và lựa chọn áp dụng ngay (`Settings.Set`); ô nhập và số áp dụng khi nhấn Return (`Settings.Typed`, `Commit`), để giá
trị gõ dở không bị kẹp lại dưới con trỏ. Trang General có Reset all; trang Keymap liệt kê mọi lệnh kèm phím và mở file
key map hoặc phím mặc định (`UserKeys.ShowDefaults`).

**`settings.json`.** `SettingsFile` ghi `~/.lotuspad/settings.json` gồm những gì khác mặc định, lồng theo dấu chấm, mỗi
lần một cài đặt đổi, trừ khi file đã nói đúng như vậy (để file người dùng tự viết giữ được comment). Nó được đọc đè lên
`settings.properties` khi khởi động và khi lưu trong editor: key bị bỏ đi trở về mặc định; key lạ hoặc giá trị sai kiểu
được báo trong một thông báo. Cho phép comment và dấu phẩy cuối. `.lotuspad/settings.json` của project được đọc khi mở
thư mục và khi lưu, và đặt các cài đặt trong `Options` đè lên của người dùng; cài đặt có trường riêng vẫn thuộc người
dùng (`.editorconfig` vẫn quyết định thụt lề). Open Default Settings ghi mọi cài đặt kèm dòng mô tả và các giá trị. Lệnh
trong palette: Open Settings File (⌥⌘,), Open Project Settings File, Open Default Settings, Open Default Key Bindings,
Select Theme.

**Những gì các vùng làm cho chạy được** (mỗi thứ có test, liệt kê trong lớp của vùng): trong editor là hình dạng và
nhấp nháy của con trỏ, dòng hiện tại, các chỗ trùng, vùng chọn bo góc, khoảng trắng, thước cột và độ dài dòng ưa thích,
số dòng tương đối, cột gập và độ rộng số dòng, cuộn qua dòng cuối, lề và tốc độ cuộn, ⌘-cuộn để phóng to, độ trễ hover,
phím thêm con trỏ, ẩn con trỏ chuột, ngoặc tô màu, tự bao vùng chọn, các kiểu thụt lề và dán có thụt lề, comment và
danh sách nối tiếp khi Enter, kiểu xuống dòng, mở file Markdown dạng xem trước, gợi ý hoàn thành, gợi ý chữ ký, mức
nghiêm trọng của lỗi và lỗi sau dòng (`lotus.api.EditorOptions`, `lotus.core.Decor`); trong terminal là shell, thư
mục, biến môi trường, môi trường ảo Python, font, chiều cao dòng, con trỏ, độ tương phản APCA, cuộn chuột, copy khi
chọn, link khi chương trình giữ chuột, chuông, tiêu đề, và lúc mở, chiều cao, số đếm của panel; thoát, đóng khi không
còn tab, đóng file đã bị xoá, mặc định của tìm trong file và trong project, smart case, quay vòng, tìm khi gõ, điền sẵn
từ cần tìm, file bị bỏ qua, lịch sử palette, `file_scan_exclusions` (`Globs`), các mục trên status bar, tab (thanh tab,
icon, màu git, phía và cách hiện nút đóng, tab nào hiện sau khi đóng, tối đa N), tab xem trước, khung không được chọn,
panel thư mục và outline (file ẩn, sắp xếp, icon, màu git, thư mục in đậm, thụt lề, đường dẫn hướng, tự hiện); blame
trong dòng (tóm tắt, ngày, độ trễ, khoảng cách, cột), tắt git, màu trạng thái, vạch diff, nút stage và restore, tự fetch,
glob và phạm vi của dự đoán, tóm tắt hội thoại, nhắc plan (`AgentOptions.planReminder`), thông báo, mở sẵn thẻ sửa file
và lệnh, phần suy nghĩ, thời gian mỗi lượt, phím gửi và chiều cao của khung soạn tin.

**Không làm**, vì Lotuspad không có tính năng đó hoặc nó là cả một hệ thống riêng: các trang Debugger, Collaboration,
Network và Developer; extension, telemetry, tự cập nhật, profile và cài đặt theo kênh phát hành hay theo hệ điều hành;
chế độ vim và helix, which-key, bộ phím gốc; multibuffer, sticky scroll, inlay hint, code lens, semantic token, vùng gập
từ LSP, kéo thả chữ, tài liệu trong danh sách gợi ý, làm mờ code thừa; terminal nhấp nháy hoặc đặt ở cạnh bên; panel
thư mục ở bên phải, tự gộp thư mục, kéo thả; hộp thoại của hệ thống, định dạng tiêu đề cửa sổ, nhiều cửa sổ, bố cục căn
giữa, hướng chia khung; file riêng tư; diff so với nhánh mặc định, kiểu hunk đã stage, blame trên status bar; ẩn mọi
tính năng AI, âm thanh, giữ máy không ngủ, tự đặt tên phiên. Menu ứng dụng của macOS giữ một mục Settings: các mục của
nó chạy lệnh bằng phím tắt (ADR 0011), mà các lệnh này không có phím tắt.

Test: `SettingsCatalogLawsTest` (key không trùng, mặc định hợp lệ, đọc lại đúng giá trị đã đặt sau khi chuẩn hoá, một
cài đặt không làm đổi cài đặt khác, project thắng người dùng thắng mặc định, file properties giữ được từng cài đặt),
`SettingsFileLawsTest` (những gì in ra đọc lại được, đọc không bao giờ ném lỗi, comment và cách lồng của Zed, key bị bỏ
đi trở về mặc định), `SettingsPagesTest` (mọi trang mở được, tìm kiếm, ô nhập áp dụng khi Return, Reset all, phím tắt),
và test của từng vùng: `EditorSettingsTest`, `EditorOptionsTest`, `DecorLawsTest`, `TextEditOptionsTest`,
`RainbowLawsTest`, `TerminalSettingsTest`, `TermLookLawsTest`, `WorkbenchSettingsTest`, `WorkbenchLawsTest`,
`GlobsLawsTest`, `GitSettingsTest`, `AgentSettingsTest`, `GitAiSettingsLawsTest`.

Font: `ui_font_family` và `buffer_font_family` là ô `Setting.Font`. Mở hộp thoại thì danh sách font cài trên máy được lấy ngoài luồng UI (`SkiaText.families`, `Settings.FontsListed`); khi đang gõ vào ô font, tối đa tám font chứa chữ đã gõ hiện bên dưới, mỗi tên vẽ bằng chính font đó, bấm vào là chọn. `ui_font_family` là tên một font bất kỳ, `auvyx` cho bộ font đi kèm, hoặc để trống để dùng font hệ thống (`Prefs.uiFonts`; `uiFont` của file cũ vẫn có tác dụng khi ô này trống); code giữ font riêng của nó. Test trong `FontSettingTest`.
