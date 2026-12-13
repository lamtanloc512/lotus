# 135. Mục Keymap có tìm kiếm, và mọi phím được viết theo nền tảng của nó

> Bản tiếng Anh: [0135-keymap-search-and-platform-keys.md](0135-keymap-search-and-platform-keys.md). Giữ hai bản đồng bộ trong cùng một commit.

- **Ngày:** 2026-12-13
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Settings › Keymap liệt kê cả 171 lệnh mà không có cách nào tìm, và ô tìm kiếm của
  trang chỉ tìm setting. Trên Linux và Windows, cột phím (đặt kích thước theo ký hiệu ngắn của macOS
  như `⇧⌘P`) cắt mất các nhãn dài hơn (`Ctrl+Alt+Shift+-`), trang nhắc tới thanh menu, và các gợi ý
  khắp các view được viết bằng ký hiệu của macOS bất kể nền tảng (`⌘O`, `⌘↩ to commit`, `Close
  (⌘W)`, `⌘Q again to quit`).

## Quyết định

**Mục Keymap có ô tìm kiếm riêng** (`domain.commands.KeySearch`, thuần): một lệnh được giữ khi mọi
từ của truy vấn nằm trong nhóm, tên, id hoặc phím của nó, theo cách nền tảng này viết
(`Ctrl+Shift+P`) hoặc theo cách file key map viết (`mod-shift-p`), không phân biệt hoa thường. Ô tìm
giữ chữ của nó như bản nháp `keymap.search` của trang (`SettingsMessage.Typed`); bên cạnh là số lệnh
được giữ trên tổng số. Ô tìm kiếm chung của trang liệt kê các phím tắt khớp (tối đa 30) dưới các
setting khớp.

**Phím được viết theo nền tảng.** Cột phím rộng theo nhãn của nó; thanh menu chỉ được nhắc trên
macOS. Mọi gợi ý và tooltip có nêu phím đều gọi `ui.KeyLabels.of("mod-o")`, viết chúng như key map
viết cho nền tảng của tiến trình (`⌘O` trên macOS, `Ctrl+O` ở nơi khác); một handler dùng nền tảng
trong state (`Keymap.Keys.parse(...).label(s.commands().platform())`); chữ của một setting nêu cả
hai (`⌘-click (Ctrl-click on Linux and Windows)`).

## Hệ quả

- Một view nêu phím không được tự viết ký hiệu; `KeyLabels` là cách duy nhất.
- Luật: `KeySearchLawsTest` (truy vấn rỗng giữ tất cả, mọi từ nằm trong thứ được giữ, truy vấn dài
  hơn không giữ nhiều hơn, một lệnh được tìm thấy bằng phím Linux và bằng dạng key map).
