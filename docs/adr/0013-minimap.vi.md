# 13. Minimap

> Bản tiếng Anh cho agent: [0013-minimap.md](0013-minimap.md).

- **Ngày:** 2026-12-02
- **Trạng thái:** Đã chấp nhận

## Quyết định

nhấn lên băng thì nắm băng đúng chỗ đã nhấn, nhấn chỗ khác thì căn giữa băng tại con trỏ, và cả hai tiếp tục thành cú kéo cho tới khi nhả chuột, kể cả ngoài dải (con trỏ được coi như ở điểm gần nhất của dải, nên không gì khác phản ứng, không chọn chữ và không mở hover). Một hàm thuần, `MiniScale` trong `lotus.core`, ánh xạ con trỏ sang độ cuộn cho cú nhấn, cú kéo và việc vẽ băng; trạng thái nắm nằm trong `Area` của editor. File có bản thu nhỏ cao hơn dải thì chỉ hiện một cửa sổ trượt theo editor, và cú kéo đi theo cửa sổ đó. Mục "Minimap" trong Settings (`Prefs.minimap`, mặc định bật) và lệnh Toggle Minimap trong bảng lệnh ẩn nó đi.
