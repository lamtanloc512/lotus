# 44. Đóng tab và vùng chọn

> Bản tiếng Anh cho agent: [0044-closing-and-selections.md](0044-closing-and-selections.md).

- **Ngày:** 2026-12-04
- **Trạng thái:** Đã chấp nhận

## Quyết định

đóng một tab có thay đổi chưa lưu thì hỏi, như mọi trình soạn thảo: một hộp thoại (`Unsaved.Ask`, một `Harness.Dialog`) với Save (Enter), Don't Save và Cancel (Escape); Save ghi tệp rồi đóng tab khi việc ghi xong (`Pad.Model.closing`, các tab chờ được lưu; lưu lỗi thì tab ở lại), tệp mới được đặt tên trong thanh Save As trước (bỏ ngang thì tệp vẫn mở); Close Others, Close Right, Close Left và Close All đóng ngay các tab sạch và hỏi chung về các tab đã sửa (Save All); Close Clean để chúng lại. Nó thay cho việc bấm ⌘W hai lần. Chọn một đoạn chữ thì đánh dấu những chỗ khác trong tệp có cùng đoạn đó, ở mọi ngôn ngữ và không cần server (`Occurrences`: một dòng dài 1 đến 200 ký tự, không trống; phân biệt hoa thường; một từ trọn vẹn chỉ tìm từ trọn vẹn; tối đa 2.000, tính một lần cho mỗi văn bản và vùng chọn), vẽ bằng màu `info` của giao diện, ưu tiên hơn phần tô sáng của server cho ký hiệu tại con trỏ. Luật trong `OccurrencesLawsTest` (mỗi chỗ chứa đúng đoạn đã chọn và không chạm vùng chọn, các chỗ theo thứ tự và tách nhau, một từ chỉ tìm từ trọn vẹn, không có gì khi vùng chọn rỗng, trống hoặc nhiều dòng); headless trong `LotuspadTest` (Save, Don't Save, Cancel, Close All, tệp mới).
