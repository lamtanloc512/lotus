# 134. Tab Statistics là một bảng

> Bản tiếng Anh: [0134-statistics-as-a-table.md](0134-statistics-as-a-table.md). Giữ hai bản đồng bộ trong cùng một commit.

- **Ngày:** 2026-12-13
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Tab Statistics (ADR 0124) vẽ một thẻ cho mỗi turn và, khi mở ra, một thẻ cho mỗi
  step, mỗi thẻ có lưới số liệu riêng. Một session hai mươi step chiếm nhiều màn hình, và không thể
  đọc cùng một số liệu của hai step theo một cột.

## Quyết định

**Mỗi turn một dòng, mỗi step một dòng, trong các cột cố định.** Turn hoặc step; cái khởi động nó
(request, hoặc lúc step bắt đầu, tới mili giây); việc nó làm (các tool với số lần gọi theo màu của
chúng, các lỗi, nếu không thì câu trả lời); context, output, cache hit, first token, model time,
output speed và tool time; và tổng thời gian dưới dạng thanh theo tỉ lệ so với turn dài nhất, bên
cạnh con số. Tên cột đứng trên các dòng và không cuộn. Dòng của turn nằm trên nền muted và khi nhấn
thì gập/mở các step; dòng của step hiện mục của nó trong chat (`HeaderMessage.Open`). "cache miss"
vẫn hiện trên step có tỉ lệ cache giảm.

**Các tùy chọn của bảng được giữ cùng trạng thái gập** (`Inspect.Figures.totals`, `delta`,
`cumulative`; `HeaderMessage.Table`): một dòng Total kết thúc bảng với số liệu của cả session
(`Statistics.across`: của các turn như số liệu của turn là của các step) và các con số đếm; mỗi
context kèm mức tăng so với dòng trước (turn với turn, step với step); và context là của lần gọi
mới nhất hoặc cộng dồn qua các step tới dòng đó (`Statistics.cumulative`), dòng Total thì cộng dồn
qua các turn. Nhấn nhãn bên cạnh công tắc cũng bật/tắt nó. Expand all và Collapse all vẫn giữ.

**Vẫn không tốn gì khi không có gì đổi.** Các dòng là record của instance turn hoặc step và những gì
hiện ra từ nó; một dòng bằng dòng đã liệt kê trước là chính instance đó, và `ui.split` có key trong
một cột lazy chỉ vẽ các dòng gần vùng nhìn (ADR 0126).

## Hệ quả

- Số ký tự mà các lần gọi của một turn trả về và thanh lần gọi theo tool không còn hiện; số lần gọi
  theo từng tool thì có.
- Session lưu trước khi có thời gian vẫn hiện "—" ở hầu hết các ô, như trước (ADR 0031).
- Luật: `StatisticsTableLawsTest` (số liệu của session là tổng của các turn, context cộng dồn),
  `StudioStatisticsViewTest` (cột, gập, các tùy chọn), `StudioTimingViewTest` (mức tăng của
  context).
