# 148. Diff hiện hai bên cạnh nhau, nối bằng các dải

> Bản tiếng Anh: [0148-split-diffs-with-bands.md](0148-split-diffs-with-bands.md). Giữ hai bản đồng bộ trong cùng một commit.

- **Ngày:** 2026-12-14
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Hộp thoại diff và review của Lotus Studio chỉ hiện thay đổi trong một cột; review của
  Lotuspad đầu tiên còn hiện hai bên cạnh nhau, dòng của mỗi bên trong một cột riêng và mỗi đoạn thay
  đổi được nối qua một rãnh bằng một dải cong.

## Quyết định

**Một setting chọn cách hiện**: `git.diff_view` (Settings › Version Control › Diffs), `unified` hoặc
`split`, đọc và ghi qua `DiffView.split` và `DiffView.layout`; header của hộp thoại diff và của
review có công tắc Unified | Split để đặt nó.

**Split vẽ như Lotuspad đầu tiên**: với mỗi hunk, dòng của file cũ bên trái và của file mới bên phải,
mỗi bên một cột riêng với số dòng của nó, các hàng cùng chiều cao (`ConflictDialog.rowHeight`), và
một rãnh ở giữa có các dải nối từng đoạn thay đổi (`domain.git.Ribbons`, chép từ `lotus-pad`: khối,
khoảng trống, hình vẽ); bên nào không có dòng của một đoạn thì có một vạch mảnh ở chỗ dòng của bên kia
chen vào (`ConflictDialog.sides`). Cả hai bên giữ màu cú pháp, trạng thái lexer tách riêng cho văn bản
cũ và mới. Before và After đặt tên hai bên. Trong review, bấm một dòng ở bên nào cũng chọn nó để
comment, comment viết dưới hunk của nó.

## Hệ quả

- Hunk cả file của một file chưa được theo dõi hiện thành một dải từ chỗ trống bên trái.
- Luật: `RibbonsLawsTest` (mỗi dòng bị xoá được đếm một lần bên trái, mỗi dòng thêm một lần bên phải,
  theo thứ tự; các khối không chồng nhau; mỗi khối không có hàng ở một bên có một khoảng trống ở bên
  đó); ảnh `studio-git-diff-split` và `studio-review-split`.
