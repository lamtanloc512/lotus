# 107. Minimap của một frame tốn đúng màn hình nó vẽ, không tốn độ dài file

> English copy: [0107-minimap-and-overlay-cost.md](0107-minimap-and-overlay-cost.md). Giữ hai bản khớp nhau trong cùng một commit.

- **Ngày:** 2026-12-09
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Một bản ghi JFR của Lotuspad đang chạy (827 s, một editor mở minimap) cho thấy 10.7% mẫu thực thi của main thread nằm trong `RopeTree.lineStart`, và tất cả đều đi vào từ `Editors.minimap`: mỗi frame đi qua rope một hai lần cho từng dòng thu nhỏ, tô màu lại toàn bộ số dòng đó, và tìm màu cho từng từ bằng một `Stream`. Cũng bản ghi ấy quy 29.3 GB `Object[]` cho `Interaction$Overlay.<init>` — 35 MB/s trên UI thread — vì record đó copy năm identity map mỗi frame, mà chính frame vừa tạo ra chúng. Cả hai là chi phí một frame trả lại cho cùng một file, và cái đầu tăng theo độ dài file.

## Quyết định

- **Mỗi dòng thu nhỏ được tính một lần.** `Editors` giữ một `Mini` cho mỗi editor (`NodeId`): các dòng đã tính và các mark ở gutter dưới dạng thanh. Nó được giữ khi `DisplayMap` làm ra nó vẫn là cùng một instance — `DisplayMap.cached` intern map đó, nên cùng text, folds, wrap, inline block, inlay và width cho cùng một map — và khi highlighter, bề rộng dải và các mark ở gutter không đổi. Một lần sửa hay một lần đổi kích thước tạo map mới và bỏ toàn bộ. Một dòng giữ vị trí của nó trong các dòng của file và các đoạn cột không trắng kèm màu của từng từ, nên một frame chỉ dựng các hình chữ nhật của cửa sổ nó vẽ.
- **Số dòng giữ lại bị chặn hai lần.** Một editor giữ `MINI_ROWS` (4096) dòng, dòng lâu không hiện bị bỏ trước, nên cuộn thì mỗi dòng chỉ được tính một lần; và số miniature được giữ bị chặn theo số lượng (`MINI_EDITORS`, 32) và theo số ký tự của text (`MINI_CHARS`, 16 M), cái lâu nhất bị bỏ, nên editor đã đóng không để lại gì.
- **Màu của một từ là một lượt đi, không phải stream.** Các run của một dòng đã sắp xếp, nên mỗi từ hỏi run kế tiếp có thể chứa nó: không `Stream`, không lọc từng từ trên token của dòng.
- **Overlay giữ chính các map được đưa.** `Interaction.Overlay` bọc bốn map của các box đã đặt trong `Collections.unmodifiableMap` thay vì copy mỗi map sang một `IdentityHashMap` mới. Người gọi đưa những map vừa tạo, so các box đó theo identity, và không sửa chúng nữa: overlay của một frame được tạo và vẽ ngay, và constructor công khai nói rõ điều đó.

## Số đo

- JFR, trước: `RopeTree.lineStart` 10.7% mẫu của main thread, `Interaction$Overlay.<init>` 29.3 GB `Object[]` trong 827 s; 37 frame dài hơn 100 ms, dài nhất 218 ms, khi cuộn.
- `LongBench blame -Dbench.lines=5000`, trước → sau: một frame 0.11/0.32 ms và 69 KB → 0.10/0.20 ms và 63 KB.
- `LongBench minimap -Dbench.minimap.lines=5000` (file 5,000 dòng có minimap và màu cú pháp, 2,814 block trong miniature), trước → sau: frame không đổi gì 45 → 38 KB; một bước cuộn 2.15/3.83 ms → 1.97/3.16 ms (median/p95), cấp phát như nhau. Bước đó phần lớn là các dòng của vùng text, thứ quyết định này không đụng tới.

## Hệ quả

- Miniature của một frame giờ tốn đúng số dòng dải vẽ ra; file dài gấp mười tốn như nhau ở cùng vị trí, và cuộn chỉ tính những dòng đi vào tầm nhìn.
- Các luật được kiểm trong `MinimapCacheLawsTest`: miniature dựng từ các dòng đã giữ bằng miniature đi từ đầu (mọi độ dài file, mọi vị trí cuộn), một bước cuộn làm cửa sổ dịch đi thì vẽ đúng như đi từ đầu, file khác không bao giờ được vẽ từ file đã nhớ, và số miniature giữ lại nằm trong chặn.
- Người gọi nào giữ map đã đưa cho `Overlay` rồi sửa sau đó sẽ sửa một frame đã tạo; hợp đồng của record nói không được, và mọi người gọi đều nằm trong `lotus.core`.
- Phần còn lại trên đường cuộn là các dòng của vùng text, decoration và thanh cuộn, thứ quyết định này không đụng tới.
