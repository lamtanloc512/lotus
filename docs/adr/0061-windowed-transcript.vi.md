# 61. Transcript theo cửa sổ

> Bản đọc tiếng Việt của [0061-windowed-transcript.md](0061-windowed-transcript.md). Sửa cả hai trong cùng một commit.

- **Ngày:** 2026-12-05
- **Trạng thái:** Chấp nhận
- **Bối cảnh:** Xem [ADR 0059](0059-incremental-frames.vi.md) và [`stability.vi.md`](../research/stability.vi.md), "Phiên dài". Sau các frame dùng lại, một cuộc hội thoại dài vẫn đặt mọi mục: 171.526 box ở 8.000 mục. Mỗi cây mới bị dịch theo offset cuộn của nó từng box một, `Index` của nó duyệt mọi box, và mỗi bước lăn chuột dựng một cây đã dịch, nên một lần refresh mất 128 ms và một bước lăn chuột 55 ms ở 8.000 mục, và heap giữ 117 MB.

## Quyết định

Một cột có thể được **theo cửa sổ** (`Style.windowed`, `Node.Box.windowed()`), giống `content-visibility: auto` của CSS. Nó đo mọi con, nên chiều cao và thanh cuộn của nó chính xác, nhưng chỉ sắp xếp những con gần phần mà box cuộn của nó đang hiện. Cột của transcript là cột theo cửa sổ.

- **Khi nào áp dụng.** Cột nằm trong một box cuộn (`scrollY`), layout như một cột, không xuống dòng và không cuộn ngang, và mọi con đều có key. Nếu không, cờ này không làm gì. Cờ không được kế thừa.
- **Dải.** Các con chạm vào phần đang hiện của box cuộn, mở rộng thêm một chiều cao của nó ở trên và ở dưới, thì có box. Phần còn lại không có box, và chiếm chỗ của chúng. Luật (`WindowedLayoutLawsTest`): một con có box thì có đúng box mà nó có khi không theo cửa sổ; cột cao bằng khi không theo cửa sổ; mọi con đang hiện đều có box và các con có box là một dải liền; layout lại từ lần layout trước bằng một layout mới; một cột có con không có key thì đặt tất cả.
- **Layout theo một offset.** `Layout.measure(tree, viewport, text, previous, Windows)` layout theo offset của mỗi box cuộn như đang hiện trên màn hình (`Interaction.windows`, giá trị hiện tại của một track cuộn khi nó đang chạy). `Measured.windows()` nêu tên mỗi cột theo cửa sổ, dải con có box của nó, và các offset mà dải đó còn phủ phần đang hiện (`Windows.Placed.covers`). Một cột đã theo cửa sổ không được lấy lại từ lần layout trước theo identity.
- **Cuộn xa thì layout lại không cần view.** Sau mỗi bước, host gọi `Loop.window(Interaction.windows(state))`. Khi cây đã layout không còn phủ các offset, loop layout lại cùng cây đó (không gọi view, mọi kích thước đã đo được dùng lại) và host gửi một `Refresh`. Một lần cuộn mượt về đầu layout lại nhiều lần khi track chạy, mỗi lần chỉ dải.
- **Một con quay lại không vào và không ra.** `Stage` giữ các cửa sổ của lần layout cuối. Một box mà cột của nó giữ key của nó nhưng không có box thì không mới khi nó xuất hiện và không mất khi nó biến mất, nên `enter` và `exit` chỉ chạy cho các mục được thêm vào hoặc bỏ khỏi danh sách.

Trung vị trên CPU (`LongBench frames`), trước và sau, ở 2.000 mục (42.976 box khi không theo cửa sổ) và 8.000 mục (171.526):

| Mỗi lần gọi | 2.000 trước | 2.000 sau | 8.000 trước | 8.000 sau |
|---|---|---|---|---|
| Box được đặt | 42.976 | 360 | 171.526 | 360 |
| Refresh sau một tin nhắn | 13.3 ms | 0.40 ms | 128 ms | 0.39 ms |
| Bước lăn chuột | 8.2 ms | 0.08 ms | 55 ms | 0.09 ms |
| View | 6.1 ms | 3.4 ms | 26 ms | 8.6 ms |
| Layout | 2.3 ms | 1.0 ms | 15 ms | 4.1 ms |
| Tick đồng hồ | 0.97 ms | 0.02 ms | 5.1 ms | 0.02 ms |
| Di chuyển con trỏ | 1.87 ms | 0.05 ms | 8.8 ms | 0.05 ms |
| Heap sau GC | 39 MB | 31 MB | 117 MB | 86 MB |

View cũng rẻ hơn vì các phần nó dựng giờ so sánh bằng một hash tính một lần (syntax và theme) và phần kết thúc của một lượt được memo. Lăn qua 8.000 mục, 240 bước lên rồi xuống lại, layout lại cây 16 lần, mỗi lần tối đa 4.1 ms; trung vị của một bước lăn chuột vẫn là 0.07 ms.

Những gì chưa làm:

- Việc chọn text, Copy của nó và focus bằng Tab chỉ thấy các con có box, nên một vùng chọn sao chép text của các con đang được đặt lúc nó được sao chép.
- State của runtime bên trong một con không có box bị quên như với mọi box biến mất: một offset cuộn bên trong nó, caret và undo của một editor. Các mục của transcript không giữ cái nào đáng kể.
- View và layout vẫn đi qua mọi mục (tra memo, kích thước đã đo), nên chúng tăng theo transcript, một lượng nhỏ cho mỗi mục.
