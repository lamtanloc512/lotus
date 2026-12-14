# 143. Một phím gõ tốn đúng phần nó thay đổi

> Bản tiếng Anh (agent đọc): [0143-a-typed-key-costs-what-it-changes.md](0143-a-typed-key-costs-what-it-changes.md). Sửa bản này thì sửa cả bản kia trong cùng một commit.

- **Ngày:** 2026-12-14
- **Trạng thái:** Chấp nhận
- **Bối cảnh:** Trong trình soạn thảo của Lotus Studio, một ký tự gõ vào cấp phát khoảng 1 MB ở
  tệp 300 dòng, 1,2 MB ở 3.000 dòng và 2,5 MB ở 20.000 dòng (`StudioBench`). Với 2.000 inlay hint
  và 1.500 tên được tô màu, mỗi ký tự tốn 2,8 MB. Hồ sơ cấp phát JFR cho thấy số byte đi đâu:
  - Language server giả của bench đổi cả rope thành `String` ở mỗi lần sửa. Đây là phần duy nhất
    tăng theo độ dài tệp. `LspClients` chỉ gửi phần sửa cho server nhận thay đổi tăng dần, và gửi
    ngoài luồng UI.
  - `Studio.look()` tạo một `Theme` mới ở mỗi lần gọi. Vì thế mọi view giữ node theo danh tính của
    theme đều bỏ chúng ở mỗi khung hình. Bộ nhớ đệm hàng của bảng thư mục (16.384 hàng) trượt ở mọi
    hàng.
  - Phím tắt của cửa sổ tốn khoảng 200 KB mỗi khung hình. Mỗi phím tắt tìm lệnh trong cả danh sách,
    viết lại phím của nó, rồi chép lại danh sách handler qua `Box.onKey`. Công việc vì thế tăng theo
    bình phương số phím tắt.
  - Mỗi setter của `Style` tạo hai đối tượng 46 trường, một builder và một style. Đây là chỗ cấp phát
    lớn nhất.
  - Thanh hoạt động, các pill tab và trang hiện khi chưa mở tệp nào được dựng lại ở mỗi khung hình,
    dù những gì chúng hiện không đổi.
  - Khi bật trang trí, mỗi lần sửa đặt lại mọi hint và mark, dựng lại mọi inlay và paint, và chấm
    điểm scope của từng mark với mọi luật của syntax theme.

## Quyết định

**Cái gì không đổi thì chỉ vẽ một lần và trả lại đúng instance đó.**

- `Studio.look()` nhớ look cuối cùng nó tạo từ một look gốc, phông chữ và tỉ lệ.
- `ActivityBar` giữ thanh cuối cùng theo theme, trang và số thay đổi. `PaneView` giữ mỗi pill theo
  những gì nó hiện, trong một LRU 512 mục được xóa khi theme đổi. `StudioView` giữ trang chưa mở tệp
  theo theme.
- `AppKeys` giữ các handler phím của cửa sổ. Nó phân giải keymap một lần cho mỗi instance keymap qua
  `CommandRegistry.bound`, tra theo id. Nó giữ mỗi `Handler.OnKey` khi message của phím tắt đó không
  đổi, và trả lại cùng một danh sách khi không message nào đổi. Hộp gốc được dựng một lần với mọi
  handler.

**`Style` tạo một đối tượng cho mỗi lần gọi.** Một setter là một constructor sao chép thay một
trường. `combine` là một constructor lấy từng trường từ vế phải khi vế phải có đặt, và kết hợp
hover, active và access như trước. Các trường vẫn là final.

**Trang trí được mang qua một lần sửa, không vẽ lại.**

- `Paints.moved(from, to, shift)` mang các paint qua một lần sửa bằng cách chép ba mảng.
- `DecorView.carried` mang bản vẽ cuối sang một entry giữ đúng các hint và mark của bản vẽ đó sau
  lần sửa. Nó kiểm tra điều này theo từng vị trí, không cấp phát. Các inlay trước chỗ sửa giữ nguyên
  instance. Mọi trường hợp khác được vẽ lại.
- Style của các scope được giữ theo syntax theme và scope gốc.

**Server giả của bench giữ rope** và chỉ đổi nó thành văn bản khi một test đọc.

`DisplayMap` giữ nguyên. Không ngắt dòng thì nó là ánh xạ đồng nhất, dù có inlay nào. Có ngắt dòng
thì đường tăng dần của nó so sánh inlay mà không cấp phát, và chép các mảng hàng. Mang inlay trong
`lotus-api` mà không cần danh sách O(inlay) do vị trí tuyệt đối của `Inlay` đòi hỏi sẽ phải đổi API
của trình soạn thảo. ADR này không làm việc đó.

## Hệ quả

`StudioBench`, một ký tự gõ, thời gian trung vị và cấp phát mỗi bước, trước và sau:

| Trường hợp | Trước | Sau |
|---|---|---|
| 300 dòng | 3,4 ms, 964 KB | 0,71 ms, 473 KB |
| 3.000 dòng | 2,8 ms, 1.201 KB | 0,88 ms, 477 KB |
| 20.000 dòng | 3,6 ms, 2.570 KB | 1,03 ms, 510 KB |
| 3.000 dòng, server sẵn sàng, tắt trang trí | 6,3 ms, 1.640 KB | 1,2 ms, 699 KB |
| 3.000 dòng, bật trang trí | 7,9 ms, 2.817 KB | 1,3 ms, 999 KB |

Một lần di chuyển con trỏ giảm từ khoảng 900 KB xuống 400 KB.

Phần còn lại:

- Khi bật trang trí, một lần sửa vẫn tốn O(hint + mark) đối tượng nhỏ:
  `Decorations.Entry.moved` và các inlay sau chỗ sửa.
- Mỗi khung hình vẫn dựng lại các view khác của cửa sổ, như thanh trạng thái, thanh công cụ và node
  trình soạn thảo.
- Một tệp có server phục vụ tốn thêm khoảng 230 KB mỗi phím so với tệp không có server.

**Luật:**

- `PaintsLawsTest`: `moved` bằng `Paints.of` của các paint được dời từng cái một.
- `DecorViewLawsTest`: bản vẽ mang qua một lần sửa bằng bản vẽ lại từ đầu; một câu trả lời mới không
  được mang qua.
- `CommandRegistryLawsTest`: `bound` là các phím tắt của lệnh đã đăng ký theo thứ tự keymap, và
  `keys` là `bound` được hỏi theo trạng thái.
- `AppKeysLawsTest`: các handler là phím của registry, cùng một danh sách khi message không đổi; hộp
  gốc thêm Escape, ⌘↩ và handler chord sau chúng.
- `AccessLawsTest` và các test monoid của `Style` giữ cho `combine` mới.
