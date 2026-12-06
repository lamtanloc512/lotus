# 78. Bind và split: phần chỉ được vẽ lại khi thứ nó đọc đổi

> Bản tiếng Anh: [0078-binds-and-splits.md](0078-binds-and-splits.md). Giữ hai bản đồng bộ trong cùng một commit.

- **Ngày:** 2026-12-06
- **Trạng thái:** Đã chấp nhận (đã xây: `bind`, `split`, transcript, các block của một câu trả lời, style của kit; chrome còn để sau)

## Bối cảnh

[ADR 0059](0059-incremental-frames.vi.md) cho một frame dùng lại phần không đổi, theo node instance. View vẫn chạy từ
root ở mỗi frame và tìm phần không đổi bằng cách tra từng phần trong một memo (`HarnessView.PARTS`). Với transcript có
windowing ([ADR 0061](0061-windowed-transcript.vi.md)) layout giữ phẳng, nhưng view thì không: khi agent đang stream,
một frame cấp phát 1,3 MB ở 500 mục và 2,1 MB ở 2.000 mục (`LongBench frames`), trái với quy tắc 7, "chi phí giữ phẳng
theo độ dài session". Ở 60 frame mỗi giây, đó là khoảng 126 MB/s rác.

Lối ra, được cân nhắc trong [`fine-grained-updates.md`](../research/fine-grained-updates.vi.md): báo cho runtime biết
một phần được vẽ từ cái gì, và để nó giữ phần đó chừng nào cái đó còn như cũ. Các giá trị tách khỏi model, mỗi giá trị
đổi tại chỗ, bị loại: state vẫn là một giá trị, `update` và `view` vẫn thuần, nên test, replay và workspace được khôi
phục vẫn chạy được.

## Quyết định

**Bind là một phần được vẽ từ một giá trị.** `ui.bind(value, render)` (`Node.Bind`) chỉ được vẽ lại khi `value` tại chỗ
của nó, tức đường đi từ root, khác với frame trước; nếu không, runtime giữ node đã vẽ lúc đó, cùng instance, nên layout
và painting nhận nó nguyên vẹn. Giá trị là câu trả lời của một selector trên model duy nhất: thứ phần đó đọc. Giá trị
bằng nhau phải vẽ ra node bằng nhau.

**Split là một dãy con của một box được vẽ từ một danh sách.** `ui.split(items, key, context, redraws, render)`
(`Node.Split`) vẽ mỗi mục dưới key của nó. Một mục chỉ được vẽ lại khi nó mới, là instance khác với instance key đó có
trước, context đổi, nó trở thành hoặc thôi là mục cuối, hoặc `redraws` nói nó được vẽ ở mọi frame (có đồng hồ trong
đó). Danh sách là cùng instance với context bằng nhau thì không tốn gì; danh sách dài thêm ở cuối chỉ tốn phần cuối.

**Runtime resolve chúng trước layout.** `Binds.resolve(tree, table)` trong `lotus.core` là hàm thuần: nó thay mỗi bind
và split bằng thứ nó vẽ, dùng lại `Binds.Table` của frame trước, và trả về table cho frame sau, trong đó chỉ có các bind
và split của frame này, nên không bao giờ lớn hơn một frame. Một box đã duyệt mà không chứa bind thì không bị duyệt lại
chừng nào còn là cùng instance. `Loop` gọi nó giữa view và layout; layout, painting, cây accessibility và tree dump từ
chối một bind hay split lọt tới chúng.

**Children của một box được kiểm tra một lần.** `Node.Box` giữ children dưới dạng `Children`, một danh sách bất biến
đã biết là không có hai key giống nhau; một box được tạo lại với cùng children (mỗi lần `.gap()`, `.padding()` tạo một
box) nhận nó nguyên trạng thay vì sao chép danh sách và kiểm tra key lại.

**Transcript của Lotuspad là một split.** `HarnessView.rows` chia các part của một session: một row là một part cùng
dòng dưới lượt của nó và thời gian lượt đó chạy. Nhóm đang chạy và thẻ của các sub-agent được vẽ ở mọi frame.
`Steps.parts` giữ các part của những danh sách vừa cắt và chỉ cắt từ part chứa mục đổi đầu tiên, nên các part đứng
trước nó là cùng instance.

**Câu trả lời đang được viết chỉ vẽ block đang lớn.** `HarnessView.reply` vẽ mỗi block Markdown qua một memo theo block,
chỗ của nó và looks của câu trả lời (`BLOCKS`), nên các block đã viết giữ nguyên node.

**Các style phổ biến nhất của kit được tính một lần cho mỗi theme.** `Kit.text` và các icon button nhận một style làm
một lần cho mỗi type và size (`Kit.Looks`), không dựng từng property cho mọi text và button ở mọi frame;
`Style.combine` trả lại style kia khi style này rỗng, nên một node được style từ không có gì dùng chung nó.

Luật: `BindsLawsTest` (một cây có bind và split hiển thị giống cây mà mỗi bind và split được vẽ từ đầu, bất kể table
trước; giá trị hoặc mục không đổi giữ instance cũ; mục đổi được vẽ lại và chỉ nó; table chứa đúng các bind của frame;
key của split phân biệt nhau), `StepsLawsTest` (các part được giữ chính là các part cắt từ đầu, và danh sách dài thêm
giữ các part cũ của nó), `KitTest` (text và icon button được style một lần bằng những cái được style từ đầu, ở mọi
theme, type và size), `StyleLawsTest` (rỗng là phần tử đơn vị của `combine` ở cả hai phía).

Một frame khi câu trả lời đang stream (`LongBench frames`, median), view:

| Bước | 500 mục | 2.000 mục |
|---|---|---|
| Trước | 1,37 ms, 1.297 KB | 1,50 ms, 2.119 KB |
| Transcript là một split, children kiểm tra một lần, part được giữ | 1,16 ms, 1.038 KB | 1,01 đến 1,20 ms, khoảng 1.200 KB |
| Icon button được style một lần cho mỗi theme | 1,15 đến 1,22 ms, khoảng 915 KB | 1,07 đến 1,28 ms, khoảng 1.080 KB |
| Các block đã viết của câu trả lời được giữ | 1,14 đến 1,17 ms, khoảng 700 KB | 1,22 đến 1,33 ms, khoảng 855 KB |
| Text được style một lần cho mỗi theme | 1,03 đến 1,10 ms, khoảng 660 KB | 0,93 đến 1,21 ms, khoảng 825 KB |
| Split tìm mục đổi tại chỗ của nó | 0,96 đến 1,05 ms, khoảng 643 KB | 0,81 đến 0,86 ms, khoảng 755 KB |

Vậy một frame đang stream tốn khoảng một nửa thời gian và cấp phát khoảng một phần ba so với trước (khoảng 45 MB/s ở 60
frame mỗi giây, so với 126), và tăng session từ 500 lên 2.000 mục chỉ thêm 17%, so với 63%. Layout vẫn ở khoảng 175 và
235 KB. Một bind cho mỗi part của danh sách dài không giúp được gì: view vẫn dựng một giá trị cho mỗi part và table một
chỗ cho mỗi part, tốn hơn cái tiết kiệm được (2.310 KB); split trên cả danh sách là dạng đúng cho danh sách dài, bind là
dạng đúng cho vài part lớn. Phần còn lớn theo là vài reference cho mỗi mục: các mảng của split, danh sách row, và việc
kiểm tra key của box mới của column.

## Để sau

- Bind cho chrome (toolbar, header, composer, status bar): khoảng một phần năm những gì một frame đang stream còn cấp
  phát.
- Chỉ parse phần cuối của câu trả lời đang được viết; hiện nay text của nó được đọc nguyên ở mỗi frame và các block được
  so sánh.
- Split cho các danh sách dài khác còn giữ một `Memo` viết tay (panel thư mục, trang Git, references, problems).
- Selector giữ trong node, để một frame chỉ có giá trị bound đổi không cần chạy view từ root.
