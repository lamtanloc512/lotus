# 59. Frame tăng dần

> Bản đọc tiếng Việt của [0059-incremental-frames.md](0059-incremental-frames.md). Sửa cả hai trong cùng một commit.

- **Ngày:** 2026-12-04
- **Trạng thái:** Chấp nhận
- **Bối cảnh:** Xem [`stability.vi.md`](../research/stability.vi.md), "Phiên dài". Một phiên agent dài chậm dần theo độ dài của nó. Mỗi message dựng lại toàn bộ view, layout lại toàn bộ cây và đi qua nó vài lần cho mỗi sự kiện input. Ở 2.000 mục, một từ được stream tốn 77 ms view và 80 ms layout trên CPU, và một lần di chuột tốn 23 ms.

## Quyết định

Một frame chỉ làm lại những gì đã đổi. View vẫn là hàm thuần của state, và runtime dùng lại những gì nó đã tính cho các phần giống nhau.

- **Cùng một instance node là cùng một layout.** `Layout.measure(root, viewport, text, previous)` lấy lại những gì lần layout trước đã tính, theo instance node: kích thước theo chiều rộng, chiều rộng min-content, và box đã đặt khi node được đặt vào cùng một hình chữ nhật. Một box được lấy lại nguyên vẹn mang theo cây con của nó, không phải đi qua. `Measured` giữ những gì lần chạy của nó tìm được (`Layout.Answers`) chỉ cho lần chạy kế, nên không có gì lớn quá một cây. Việc dùng lại cần cùng một `TextMeasurer`. Luật (`LayoutReuseLawsTest`): kết quả bằng một lần layout từ đầu, bất kể trước đó đã layout gì và trong viewport nào. `Loop` layout mỗi state mới theo cách này.
- **View giữ instance của phần không đổi.** Một phần được memo theo đúng những gì nó đọc, nên input bằng nhau cho cùng một node: `HarnessView.PARTS` lấy khóa cho một phần của cuộc hội thoại theo các mục của nó, id, phase và trạng thái bận của phiên, nó có phải phần cuối không, các thẻ đang mở và không bị cắt, backend, các thay đổi file, cài đặt hiển thị, syntax theme, thư mục và theme. Set và map được thay chứ không bị sửa thì so bằng identity (`Same`); các thay đổi của phiên, bị chép lại ở mỗi event, được intern mỗi frame một lần. Nhóm đang chạy và thẻ sub-agent đọc nhiều hơn từ phiên nên được dựng mỗi frame. Memo có cỡ theo phiên (8.192 mục), vì một view vẽ mọi phần theo thứ tự sẽ trượt mọi lần tra khi số phần nhiều hơn số mục.
- **Không có state mới, không có frame mới.** Một frame mà mọi message đều trả lại cùng instance state thì không render hay layout (`Loop.frame` trả về `false`), trừ khi có message lỗi hoặc cây cuối đã cũ.
- **Một bước chỉ đi qua những gì nó cần.** `Index` liệt kê, trong một lượt đi cho mỗi cây đã layout, những gì máy tương tác tìm ở mỗi bước (node nhận focus, box cần hiện ra, box có style, đang vào, đang ra và chạy vòng, chord sink). Refresh bỏ qua các editor có text, yêu cầu chọn và vị trí cuộn không đổi. Một bước trên cùng cây đã layout mà offset cuộn, track màu, hover, nhấn và cài đặt motion đúng là những cái bước trước đưa ra thì giữ offset và track của bước đó (`Interaction.Synced`); xem `stability.vi.md`, "Đổi kích thước cửa sổ".

Ở 2.000 mục (42.976 box), trung vị trên CPU, trước và sau:

| Mỗi lần gọi | Trước | Sau |
|---|---|---|
| View | 77,35 ms | 6,16 ms |
| Layout | 80,22 ms | 2,25 ms |
| Nhịp đồng hồ | 8,79 ms | 1,01 ms |
| Di chuột | 22,89 ms | 1,64 ms |
| Refresh sau một message | 59,38 ms | 15,22 ms |
| Heap sau GC | 36 MB | 39 MB |

Chưa làm ở đây: offset cuộn vẫn được áp bằng cách chép cây đã layout (`Scrolling.shift`) chứ chưa phải một phép tịnh tiến khi vẽ và hit-test, nên một bước lăn chuột và bước đầu trên cây mới vẫn đi qua nó; và transcript vẫn được dựng và layout toàn bộ, chưa chỉ gần viewport. `lotus.api` chưa có `Ui.lazy`: memo một phần trong view (một `Memo` trong Lotuspad) là cách duy nhất để giữ instance của nó.
