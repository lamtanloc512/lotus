# 142. Diện mạo của Lotus Studio là một thể hiện duy nhất khi đầu vào không đổi

> Bản tiếng Anh: [0142-studio-look-kept-by-identity.md](0142-studio-look-kept-by-identity.md). Giữ hai bản khớp nhau trong cùng một commit.

- **Ngày:** 2026-12-14
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Mỗi từ được stream trong khung Agent cấp phát khoảng 2,5 MB mỗi bước, và 7 đến
  10 MB khi phiên đã đổi một tệp 5000 dòng, dù bảng bên phải đã đóng. Một bản profile
  (`StudioBench`, các mẫu cấp phát của JFR cộng theo khung `lotus.` đầu tiên) cho thấy mọi hàng
  đang hiện của cuộc trò chuyện bị vẽ lại ở mỗi từ. Split của các hàng giữ một hàng khi ngữ cảnh
  bằng nhau, và ngữ cảnh giữ theme theo danh tính; `Studio.look()` tạo một `Look` mới, nên một
  `Theme` mới, ở mỗi lần gọi (`Look.with` cho phông và cỡ chữ giao diện). Ngữ cảnh đổi mỗi khung,
  cột lười bỏ các hàng của nó, và phần cuối của lượt đã xong chạy `FileChange.counts`, một phép
  diff Myers trên cả tệp, ở mỗi khung (64% số byte trong phiên đó). Phần còn lại là việc tìm lệnh
  của key map bằng cách duyệt registry một lần cho mỗi phím, và hộp gốc bị sao chép một lần cho mỗi
  phím gán.

## Quyết định

**`Studio.look()` trả về cùng một thể hiện khi diện mạo gốc (theo danh tính), phông giao diện và
tỉ lệ chữ bằng nhau**: một memo một mục về những gì đã tạo ra nó. Các view lấy danh tính của theme
làm khóa memo thì trúng ở mọi khung.

**Số dòng thêm và bớt của một thay đổi chỉ tính một lần**: `domain.agent.ChangeCounts.of(change)`,
một `Memo` giới hạn 512 thay đổi và 64 triệu ký tự, là thứ mà phần cuối lượt, đầu phiên, tổng quan,
xem trước tệp và hộp thoại xung đột đọc thay cho `FileChange.counts`.

**Key map được gắn lên gốc mỗi khung mà không tốn công bậc hai**: `CommandRegistry.find` đọc một
chỉ mục theo id giữ cho registry được hỏi gần nhất, và `StudioView.keys` dựng danh sách handler
của gốc một lần thay vì sao chép hộp cho mỗi phím gán.

## Hệ quả

- Mỗi từ được stream tốn khoảng 1 MB mỗi bước, như nhau dù có hay không một thay đổi 5000 dòng, và
  phẳng từ 20 đến 400 lượt. Phần còn lại là các phần khác của cửa sổ được bố trí lại, và câu trả lời
  đang chạy được đọc và ngắt dòng lại khi nó dài ra.
- Luật: `LookIdentityLawsTest` (cùng một diện mạo khi cài đặt không đổi; nó theo cỡ chữ giao diện),
  `ChangeCountsLawsTest` (đúng số đếm của chính thay đổi, cùng một kết quả khi hỏi lại),
  `CommandRegistryLawsTest` (find khớp với phép duyệt, bất kể registry nào được hỏi trước).
- `StudioBench#streamedWordsWithABigChange` so sánh hai phiên sau khi khởi động, xen kẽ nhau.
