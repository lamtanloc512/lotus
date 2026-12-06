# Chỉ cập nhật phần đã đổi

> Bản tiếng Anh: [fine-grained-updates.md](fine-grained-updates.md). Giữ hai bản đồng bộ trong cùng một commit.

Câu hỏi: một session agent dài phải tốn cùng một chi phí mỗi frame bất kể độ dài (quy tắc 7). Sau
[ADR 0059](../adr/0059-incremental-frames.vi.md) và [ADR 0061](../adr/0061-windowed-transcript.vi.md), layout đã phẳng
nhưng view thì chưa. Ghi chú này cân nhắc các cách chỉ vẽ phần đã đổi và ghi lại những gì phép đo cho thấy. Quyết định
là [ADR 0078](../adr/0078-binds-and-splits.vi.md).

## Hai cách để biết cái gì đã đổi

- **Tìm ra.** View dựng cả cây từ state ở mỗi frame; runtime tìm các phần không đổi theo node instance (ADR 0059), và
  view memo hoá các phần theo thứ chúng đọc. Đơn giản và thuần, nhưng view vẫn duyệt mọi phần, và mỗi lần tra phải dựng
  một key.
- **Được báo.** Mỗi mảnh đổi của trang gắn với một giá trị báo các thay đổi của nó; runtime chỉ cập nhật các node gắn
  với thứ đã đổi, và không có gì chạy từ root. Một danh sách được ánh xạ theo key thành một node cho mỗi mục, mỗi node
  nhận thay đổi của mục của nó, nên danh sách đổi ở một mục chỉ chạm một node.

## Giá trị nằm ở đâu

Được báo cần những giá trị biết đổi. Hai chỗ đã được cân nhắc:

1. **Giá trị tách riêng, mỗi giá trị đổi tại chỗ.** Mỗi phần giữ các giá trị đổi của riêng nó và đặt chúng. Rẻ và trực
   tiếp, nhưng state không còn là một giá trị: test chạy cửa sổ headless, replay session, workspace được khôi phục và
   "không có state mới thì không có frame mới" đều dựa trên một giá trị.
2. **Giá trị suy ra từ một model duy nhất (được chọn).** Model vẫn là state duy nhất và `update` vẫn thuần. Một phần nói
   nó đọc gì bằng một giá trị tính từ model, câu trả lời của một selector, so bằng `equals`; runtime giữ phần đó chừng
   nào giá trị còn bằng nhau. Một `update` là một transaction: không gì hiển thị một nửa thay đổi.

## Đã đo gì

`LongBench frames`, một câu trả lời đang stream vào session 500 và 2.000 mục, view mỗi frame:

| Bước | 500 mục | 2.000 mục |
|---|---|---|
| Trước | 1,37 ms, 1.297 KB | 1,50 ms, 2.119 KB |
| Một bind cho mỗi part của transcript | 1,38 ms, 1.365 KB | 1,84 ms, 2.310 KB |
| Part được `Steps.parts` giữ, không bind | 1,39 ms, 1.266 KB | 1,73 ms, 1.931 KB |
| Children của box được kiểm tra một lần | 1,36 ms, 1.198 KB | 1,51 ms, 1.800 KB |
| Transcript là một split | 1,16 ms, 1.038 KB | 1,01 đến 1,20 ms, khoảng 1.200 KB |
| Icon button được style một lần cho mỗi theme | 1,15 đến 1,22 ms, khoảng 915 KB | 1,07 đến 1,28 ms, khoảng 1.080 KB |
| Các block đã viết của câu trả lời được giữ | 1,14 đến 1,17 ms, khoảng 700 KB | 1,22 đến 1,33 ms, khoảng 855 KB |
| Text được style một lần cho mỗi theme | 1,03 đến 1,10 ms, khoảng 660 KB | 0,93 đến 1,21 ms, khoảng 825 KB |
| Split tìm mục đổi tại chỗ của nó | 0,96 đến 1,05 ms, khoảng 643 KB | 0,81 đến 0,86 ms, khoảng 755 KB |

Các profile cấp phát cho thấy gì trên đường đi:

- **Một bind cho mỗi mục của danh sách dài tốn hơn cái nó tiết kiệm.** View vẫn dựng một giá trị cho mỗi mục, còn
  runtime một chỗ và một mục table cho mỗi mục. Danh sách cần một node cho cả danh sách, giữ children theo key và so
  các mục theo instance, không cấp phát gì cho mục không đổi.
- **Việc cắt cuộc hội thoại thành part bị dựng lại ở mỗi frame,** mỗi nhóm sao chép các mục của nó: chi phí đơn lẻ lớn
  nhất, và là chi phí theo độ dài session. Giữ các part của những danh sách vừa cắt, và chỉ cắt lại từ part chứa mục đổi
  đầu tiên, đã loại bỏ nó.
- **Mỗi lời gọi style trên một box sao chép children và kiểm tra key của chúng,** nên một column 2.000 children được
  style năm lần kiểm tra 10.000 key mỗi frame. Children kiểm tra một lần, giữ dưới dạng danh sách đã biết là đã kiểm
  tra, loại bỏ nó cho mọi view.
- **Mỗi text và icon button được style từng property một,** hai style cho mỗi property: hàng trăm mỗi frame. Style của
  chúng giờ được làm một lần cho mỗi theme.
- **Câu trả lời đang viết được vẽ nguyên ở mọi frame.** Các block đã viết giờ được giữ, và chỉ block đang lớn được vẽ.
- **Một split gặp một mục đổi dựng một map của mọi key** để tìm nó ở đâu. Giờ nó nhìn chỗ của chính mục đó trước.
- **Phần còn lại chủ yếu giống nhau ở mọi độ dài:** chrome, khoảng một phần năm một frame đang stream, và text của câu
  trả lời bị đọc nguyên. Bind trên chrome là bước tiếp theo.

Lợi ích trước hết là bộ nhớ, rồi đến thời gian: một frame đang stream giờ cấp phát khoảng một phần ba so với trước, tốn
khoảng một nửa thời gian, và tăng 17% từ 500 lên 2.000 mục thay vì 63%, đó là thứ giữ cho collector yên lặng suốt một
session dài.
