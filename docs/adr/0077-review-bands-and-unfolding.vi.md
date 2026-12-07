# 77. Review: dòng gọn, mở rộng ngữ cảnh, dải nối giữa hai bên

> Bản tiếng Anh dành cho agent: [0077-review-bands-and-unfolding.md](0077-review-bands-and-unfolding.md). Đổi bản này thì đổi bản kia trong cùng commit.

- **Ngày:** 2026-12-06
- **Trạng thái:** Đã chấp nhận

## Bối cảnh

Hộp thoại review vẽ mỗi dòng diff bằng line height của editor cộng thêm padding, nên một hunk chiếm nhiều chỗ trên màn
hình. Nó chỉ hiện mỗi hunk với ba dòng ngữ cảnh: muốn xem code giữa hai hunk thì phải mở file. Chế độ Split căn hai bên
theo từng dòng, chèn dòng trống chỗ một bên không có dòng, nên một cụm thay đổi và chỗ nó đi tới không bao giờ được vẽ
thành một khối, và ở đó không có giữ hay hoàn tác từng hunk.

## Quyết định

- **Dòng gọn** (`DiffCode.dense`): review vẽ mỗi dòng diff cao đúng `DiffCode.rowHeight(size)` pixel
  (`round(size × 1.42)`, 18 px với code 13 px), code ở line height 1.3, không padding trên dưới. Header của hunk bớt một
  nửa padding. Các diff khác (transcript, panel phải) giữ dòng như cũ.
- **Mở rộng ngữ cảnh** (`Unfold`, thuần, luật trong `UnfoldLawsTest`): các hunk của một file nằm ở những đoạn của toàn
  bộ diff theo dòng (`Unfold.spans`); các dòng giữa, trước và sau chúng thành từng mảnh (`Unfold.pieces`): `Hunk`,
  `Shown` (đã mở) hoặc `Hidden`. Một đoạn ẩn là một dòng ghi số dòng nó chứa: đoạn từ 20 dòng trở xuống thì một lần bấm
  hiện hết (⇕), còn không thì ↑ mở 20 dòng ngay trên phần phía sau, ↓ mở 20 dòng ngay dưới phần phía trước, và Show all
  mở phần còn lại (`Review.Expand(path, from, to)`). Hộp thoại giữ các đoạn đã mở theo từng đường dẫn
  (`Review.Open.unfolded`, hợp lại bằng `Unfold.reveal`). Dòng đã mở được vẽ như ngữ cảnh và nhận comment như mọi dòng.
- **Dải nối giữa hai bên** (`Ribbons`, thuần, luật trong `RibbonsLawsTest`): ở Split mỗi bên liệt kê các dòng của hunk
  trong một cột riêng, và một rãnh rộng `Review.GUTTER` (56 px) ở giữa vẽ một dải cong cho mỗi cụm thay đổi
  (`Ribbons.blocks`), từ các dòng của nó bên trái sang các dòng của nó bên phải, bằng một `Node.Drawing`. Cụm chỉ xoá
  màu đỏ, cụm chỉ thêm màu xanh lá, cụm thay thế màu xám. Chiều cao dòng cố định nên các dòng của hình vẽ khớp với code.
  Dòng đã mở vẫn căn theo từng dòng với rãnh để trống. Chỗ một dải chạm vào bên không có dòng nào (chèn ở bên trái, xoá
  ở bên phải), một vạch 1 px cùng màu viền của dải chạy ngang code bên đó, giữa hai dòng, để thấy chỗ các dòng của bên kia
  được chèn vào (`Ribbons.gaps`, 2026-12-07); vạch không chiếm chỗ và không nhận con trỏ.
- **Giữ và hoàn tác từng hunk**: với thay đổi của một session (không phải của trang Git, không phải khi agent đang
  chạy), Split đặt hai icon nhỏ không có khung nền ở hai mép rãnh, ngang với dòng đầu của dải đầu tiên trong hunk:
  Revert (», lấy bên trước đè lên) ở mép trái và Keep (✓, giữ bên sau) ở mép phải; còn Unified đặt Keep (✓) và Revert (↶) ở header của hunk. Chúng gửi
  `Harness.AcceptHunk` và `RejectHunk`: hunk được giữ rời khỏi review, hunk bị hoàn tác rời khỏi file qua phép merge ba
  chiều vẫn giữ các chỉnh sửa sau đó của người dùng.
- Comment đang viết trên một dòng của hunk vẽ hai bên sẽ mở ngay dưới hunk.
