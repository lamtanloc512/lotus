# 13. Minimap

> Bản tiếng Anh cho agent: [0013-minimap.md](0013-minimap.md).

- **Ngày:** 2026-12-02
- **Trạng thái:** Đã chấp nhận

## Quyết định

nhấn lên băng thì nắm băng đúng chỗ đã nhấn, nhấn chỗ khác thì căn giữa băng tại con trỏ, và cả hai tiếp tục thành cú kéo cho tới khi nhả chuột, kể cả ngoài dải (con trỏ được coi như ở điểm gần nhất của dải, nên không gì khác phản ứng, không chọn chữ và không mở hover). Một hàm thuần, `MiniScale` trong `lotus.core`, ánh xạ con trỏ sang độ cuộn cho cú nhấn, cú kéo và việc vẽ băng; trạng thái nắm nằm trong `Area` của editor. File có bản thu nhỏ cao hơn dải thì chỉ hiện một cửa sổ trượt theo editor, và cú kéo đi theo cửa sổ đó. Mục "Minimap" trong Settings (`Prefs.minimap`, mặc định bật) và lệnh Toggle Minimap trong bảng lệnh ẩn nó đi.

Nhấn là tới đúng dòng dưới con trỏ (2026-12-04): nhấn ngoài băng giờ đưa dòng đang vẽ dưới con trỏ vào giữa editor, hoặc gần nhất có thể khi ở đầu hay cuối file (`MiniScale.rowAt`, `MiniScale.centring`), thay vì căn giữa băng tại con trỏ. Hai cách cho cùng kết quả với file mà dải hiện trọn; với file dài hơn, bản thu nhỏ là một cửa sổ trượt theo editor, nên căn giữa băng đưa tới chỗ khác với dòng được nhấn (file 3.000 dòng, nhấn dòng 175 thì tới gần dòng 1.500). Cú kéo sau đó đi tiếp từ chỗ đó mà không nhảy: cú nhấn được giữ dưới dạng `Interaction.Hold` (chỗ nhấn và đỉnh băng lúc đó, trong `Area.grab`), và `MiniScale.drag` giữ con trỏ trên băng nếu nhấn trên băng, còn không thì dời băng từ chỗ cú nhấn để lại, tới đầu file khi con trỏ chạm đỉnh dải và tới cuối file khi chạm đáy. Luật trong `MiniScaleLawsTest` (cú nhấn tới đúng dòng vẽ dưới con trỏ, dòng đó nằm trong khung nhìn sau đó; cú kéo sau cú nhấn bắt đầu từ độ cuộn cú nhấn để lại; cú kéo luôn trong file, đi theo hướng con trỏ và tới được cả hai đầu; khi cả bản thu nhỏ nằm trong dải thì băng sau cú nhấn chứa con trỏ), chạy headless trong `MinimapDragTest`.

Nhấn giữ minimap đứng yên (2026-12-08): với file có minimap trượt theo editor, dòng được nhấn đã ra giữa editor nhưng minimap lại trượt dưới con trỏ, nên dải sáng nằm xa chỗ vừa nhấn. Giờ một cú nhấn ngoài dải sáng còn giữ minimap ở chỗ nó đang được vẽ: một độ lệch giữ trong bảng độ cuộn dưới khóa `Scrolling.mini(id)` (`Interaction.miniOffset`), được `Editors.minimap` dùng khi vẽ, nên dòng vừa nhấn và dải sáng quanh nó nằm dưới con trỏ suốt lúc giữ nút. Nhả nút, độ lệch giảm dần về 0 theo `Interaction.GLIDE` và minimap trượt về chỗ độ cuộn đặt nó; độ cuộn không đổi. Kéo thì bỏ độ lệch ngay và kéo như trước, vẫn tới được hai đầu file. Nhấn lên dải sáng đang vẽ thì tính là nhấn trên dải (`MiniScale.drag(y, hold, off)`). Chế độ giảm chuyển động thì không giữ gì. Kiểm tra headless trong `MinimapDragTest.aPressHoldsTheMiniatureStillAndItEasesBackAfter`.
