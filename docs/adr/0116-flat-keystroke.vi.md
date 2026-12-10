# 116. Một phím tốn đúng những dòng nó đổi, không tốn cả file

> English copy: [0116-flat-keystroke.md](0116-flat-keystroke.md). Giữ hai bản khớp nhau trong cùng một commit.

- **Ngày:** 2026-12-11
- **Trạng thái:** Đề xuất
- **Bối cảnh:** Luật 7 của `CLAUDE.md` nói một phím không được tốn hơn khi file dài gấp mười, nhưng `FrameBench big` (một file Java sinh ra, painter raster, máy M3 Pro) đo được `view` mất 2.4 ms mỗi phím ở 10,000 dòng và 7.3 ms ở 50,000 dòng, cấp phát 5.4 và 16 MB mỗi phím. Gõ ở 90% file còn tệ hơn: một frame mất 23 ms ở 10,000 dòng và 65 ms ở 50,000 dòng, 46 ms trong số đó nằm trong `Interaction.overlay`, cấp phát 103 MB mỗi phím. JFR chỉ ra bốn nguyên nhân. Mỗi cái là một dữ kiện về cả file bị tính lại mỗi khi text là một instance mới, mà phím nào cũng tạo ra một instance mới:
  - `Runnables.cached` (các nút chạy ở gutter) là memo theo identity của text, nên phím nào cũng chạy `Runnables.find` trên cả file: `Rope.toString`, tách thành dòng và một lượt regex cho từng dòng. Riêng nó chiếm 47% mẫu thực thi của một lần chạy ở 50,000 dòng, và `find` cùng `Rope.toString` của nó chiếm khoảng 60% lượng cấp phát được lấy mẫu.
  - Minimap gọi `Highlights.rows` với key là chính `Editors.Mini` (ADR 0107), mà mỗi lần sửa lại tạo một `Mini` mới, nên phím nào cũng tô màu lại từ dòng 0 xuống tới các dòng trên màn hình. Gõ ở 90% một file 50,000 dòng thì 98% mẫu của `Interaction.overlay` nằm trong `Highlights.line`, đi vào từ `Editors.miniRow`. Mỗi `Mini` còn để lại thêm một mục trong memo của `Highlights`.
  - `Editors.longest` (bề rộng mà text cuộn ngang được, được hỏi khi caret đã cuộn sang phải) là memo theo identity của text: phím nào cũng chạy `Rope.toString` trên cả file và đọc từng ký tự.
  - `Brackets.partner` copy 200,000 ký tự quanh caret thành một string, hai lần mỗi frame, trước khi xem ký tự đó có phải dấu ngoặc không.
  Khi dòng được wrap, `DisplayMap` lấy các row của những dòng không bị sửa từ map trước đó, nhưng copy từng dòng một trên cả file.

## Quyết định

- **Những dòng một lần sửa đã đổi là một hàm duy nhất.** `Lines.changed(was, now)` cho dòng đầu tiên có thể khác, dòng cuối ở mỗi phiên bản, và `shift()`, tính từ `commonPrefix` và `commonSuffix` của hai rope: hai phiên bản của một rope dùng chung mọi thứ trừ đường đi tới chỗ sửa, nên nó tốn đúng lượt đi xuống chỗ sửa. Phần reuse của `DisplayMap` gọi nó, các dữ kiện bên dưới cũng vậy.
- **Một dữ kiện về cả file được giữ cùng text của nó, và được mang sang phiên bản sau bằng những dòng đã đổi.** Nó không bao giờ bị tính lại chỉ vì text là một instance mới.
  - **Nút chạy: một lượt quét có checkpoint.** Việc tìm của mỗi ngôn ngữ là một bước thuần trên một dòng và state trước dòng đó (`Runnables.Scanner`: package, các type mà dòng nằm trong, độ sâu ngoặc nhọn, một annotation test đang chờ, một block comment đang mở, v.v.). `Runnables.Scan` giữ state trước mỗi `MARK` (32) dòng và kết quả của từng dòng. Phiên bản mới được quét từ mark ngay trên chỗ sửa. Ở mỗi mark cũ dưới chỗ sửa (đã dời theo `shift`), lượt quét dừng ngay khi state của nó bằng state mà lượt quét cũ có ở đó; khi ấy các mark và kết quả của lượt quét cũ từ mark đó trở đi được lấy lại, đã dời. Một suite JVM cũng là một kết quả (`Outer`, type được khai báo ngoài mọi type khác), nên các suite được dựng từ kết quả chứ không từ số dòng giữ trong state. Lượt quét được giữ theo document (`Pad.Doc.id`), tối đa 32 cái và 64 M ký tự. `Runnables.find` là chính lượt quét đó, chạy từ dòng đầu.
  - **Dòng dài nhất: một histogram.** `LineLengths` đếm số dòng của mỗi độ dài, tab đã mở rộng. Một lần sửa bỏ đi độ dài của các dòng đã đổi ở phiên bản cũ và thêm độ dài của các dòng mới; dòng dài nhất là độ dài lớn nhất còn lại. Nó tốn số dòng đã đổi và số độ dài khác nhau, mà số này bị chặn bởi dòng dài nhất chứ không bởi số dòng. `Editors.longest` mang nó sang từ phiên bản đã nhớ của rope có chung nhiều nhất với phiên bản mới.
  - **Màu của minimap: một memo cho mỗi editor.** Key trong `Highlights` là `MiniLines(editor)`, nên các state phía trên chỗ sửa được giữ nguyên như với vùng text. Mỗi frame gọi `Highlights.rows` một lần cho các dòng của những row mà miniature chưa tính, thay vì mỗi row một lần.
- **`Brackets.partner` xem ký tự trước rồi mới copy cửa sổ.** Caret không đứng cạnh dấu ngoặc nào, trường hợp thường gặp, chỉ tốn một lần `charAt`.
- **Map được wrap mà không có fold thì copy nguyên các đoạn row.** Các row trước và sau chỗ sửa được copy bằng `System.arraycopy` và một vòng lặp cộng các độ dời; chỉ những dòng đã đổi được cắt lại. Có fold thì vẫn đi theo đường từng dòng một.

## Luật

- `RunnablesScanLawsTest`: một lượt quét mang qua bất kỳ chuỗi sửa nào tìm ra đúng những gì `find` tìm trên kết quả, ở mọi ngôn ngữ; một phím gõ giữa một file từ 400 dòng trở lên chỉ đọc lại nhiều nhất `2 * MARK` dòng.
- `LineLengthsLawsTest`: độ dài mang qua bất kỳ chuỗi sửa nào bằng độ dài đếm lại từ đầu; tổng các số đếm bằng số dòng, và dài nhất là dòng rộng nhất sau khi mở rộng tab.
- `LinesChangedLawsTest`: các dòng trước `first` giống nhau ở cả hai phiên bản, và các dòng sau `last` là các dòng cũ sau `lastWas`.
- `DisplayMapLawsTest.aMapWithNoFoldsMadeFromTheOneBeforeEditsIsTheMapMadeAnew`: map không có fold mang qua một chuỗi sửa bằng map dựng lại từ đầu.
- `MinimapCacheLawsTest.aKeyTypedFarDownALongFileColoursTheLinesAroundIt`: một phím ở cuối một file 3,000 đến 6,000 dòng tô màu ít hơn một phần tư số dòng, và miniature bằng miniature vẽ từ đầu; với key cũ, cùng phép thử ấy tô màu 3,153 dòng cho một phím.

## Số đo

`FrameBench big` (`-Dbench.lines`, `-Dbench.at` cho chỗ gõ phím), `editor` (2 MB, 45,296 dòng), máy M3 Pro, paint raster; một phím, tính bằng ms, median/p95, và lượng cấp phát mỗi phím. Cột sau là hai lần chạy; median trên máy này dao động khoảng 20% giữa các lần chạy.

| Kịch bản | Dòng | Trước: total | Trước: view | Trước: alloc | Sau: total | Sau: view | Sau: alloc |
|---|---|---|---|---|---|---|---|
| đầu file | 10k | 13.2/17.2 | 2.41 | 5.4 MB | 11.9/15.3, 15.7/28.4 | 1.22, 1.84 | 2.1 MB |
| đầu file | 50k | 18.9/31.2 | 7.34 | 16.2 MB | 13.8/22.5, 14.1/19.7 | 1.50, 1.55 | 2.1 MB |
| đầu file, wrap | 10k | 11.7/15.2 | 2.03 | 5.4 MB | 11.5/14.8, 11.6/15.6 | 0.94, 1.07 | 2.0 MB |
| đầu file, wrap | 50k | 17.2/27.7 | 6.97 | 16.1 MB | 14.0/26.6, 14.6/29.0 | 1.26, 1.30 | 2.0 MB |
| ở 90% | 10k | 23.3/29.1 | 2.56 | 23.2 MB | 14.0/20.9, 14.2/24.7 | 1.63, 1.64 | 1.8 MB |
| ở 90% | 50k | 64.5/69.1 | 7.69 | 103.4 MB | 15.1/37.2, 13.5/22.1 | 1.76, 1.53 | 2.1 MB |
| ở 90%, wrap | 10k | 21.9/24.5 | 2.28 | 22.7 MB | 10.0/12.1, 11.1/13.3 | 0.94, 1.00 | 1.7 MB |
| ở 90%, wrap | 50k | 62.6/68.3 | 7.32 | 104.7 MB | 12.9/21.1, 12.3/21.8 | 1.32, 1.18 | 2.0 MB |
| `editor` | 45k | 19.8/30.2, 17.8/25.2 | 7.15, 6.72 | 14.6 MB | 11.8/14.9, 15.2/22.7 | 1.16, 1.67 | 2.1 MB |

Ở 90%, `interaction` (nơi view của editor được vẽ) giảm từ 10.4 ms ở 10k và 46.0 ms ở 50k xuống 1.4 ms ở cả hai. `input` ở 50k giảm từ 1.06 xuống 0.41 ms. Việc cuộn, thứ không bị những thay đổi này đụng tới, giữ nguyên.

## Hệ quả

- Một phím tốn đúng những gì nó đổi và những gì màn hình hiện: các tổng ở trên như nhau ở 10,000 và 50,000 dòng trong phạm vi dao động của máy, và lượng cấp phát mỗi phím là 2 MB ở cả hai kích thước.
- Những chỗ vẫn chưa phẳng:
  - Một lần sửa làm đổi state của lượt quét cho phần còn lại của file (một `{` chưa đóng, một `/*` vừa mở, một dòng `package` bị đổi) quét lại tới cuối file một lần; phím sau lại cục bộ.
  - Một số việc mỗi phím vẫn tỉ lệ với file, ở tốc độ copy bộ nhớ: `Highlights` copy mảng state của các dòng (mỗi dòng nó biết một `int`) khi chỗ sửa nằm trên dòng cuối của màn hình; map được wrap copy ba mảng `int` của nó; lượt quét copy các mark (mỗi 32 dòng một mark).
  - Các kết quả của lượt quét sau chỗ sửa được dời, và các nút chạy được dựng, mỗi phím một lần cho mỗi runnable.
  - Map được wrap có fold vẫn copy row từng dòng một.
  - Mở một file, hoặc frame đầu tiên của một text chưa có phiên bản trước, vẫn đọc nó từ đầu tới cuối.
- `lotus-studio` có bản `Runnables` riêng (`lotus.studio.domain.runnables`), vẫn tìm theo identity của text; quyết định này không đổi nó.
- Dữ kiện về cả file mà một view hay một bước cần thì được giữ như `Scan`, `LineLengths` và `DisplayMap`: cùng text của nó, mang sang phiên bản sau qua `Lines.changed`, và có một luật kiểm rằng giá trị mang sang bằng giá trị tính lại từ đầu.
