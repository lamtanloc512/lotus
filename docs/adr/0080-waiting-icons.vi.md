# 80. Icon chờ là flipbook

> Bản tiếng Anh: [0080-waiting-icons.md](0080-waiting-icons.md). Giữ hai bản đồng bộ trong cùng một commit.

- **Ngày:** 2026-12-06
- **Trạng thái:** Đã chấp nhận

## Bối cảnh

Dòng đang làm của agent chỉ có một dấu hiệu làm việc: một vòng xoay ([ADR 0002](0002-animation.vi.md)). Người dùng muốn
icon chờ sinh động hơn (các chấm xoay vòng và lần lượt to lên, một ngôi sao lấp lánh, một làn sóng), chọn một kiểu
hoặc mỗi lượt một kiểu khác. `Spin`, `Pulse` và `Shimmer` dịch cả box theo một con số; không cái nào làm các phần của
một hình chuyển động lệch nhau được, và cái nào cũng xin một frame ở mỗi lần làm tươi khi nó đang hiện.

## Quyết định

- **`Cycle.Frames(frames, period)`** trong `lotus.api`: một flipbook gồm các `Drawing`, mỗi `period` một vòng, mỗi
  hình hiện trong `step() = period / frames.size()`. Như các cycle khác, nó là một style trên box bất kỳ, tuần hoàn
  theo đồng hồ tính từ mốc 0: trang ở `now` là `floor(now / step) mod n` (`Stage.frame`), nên hai flipbook cùng
  period và cùng số trang lật trang cùng lúc. Khi giảm chuyển động, nó hiện hình đầu tiên và không xin frame nào.
- **Chỉ vẽ khi trang đổi.** `Interaction.nextFrameAt` xin `now` khi một `Spin`, `Pulse` hay `Shimmer` đang hiện, như
  trước; khi chỉ có flipbook, nó xin thời điểm đổi trang sớm nhất (`Stage.nextChange`, tính từ cùng
  `floor(now / step)` nên hẹn đúng lúc trang đổi: không bao giờ trước, cũng không bao giờ sau, vì điểm đầu trang đã
  làm tròn `(k + 1) * step` được dời từng số double một tới đúng thời điểm đầu tiên của trang kế;
  `StageLawsTest.theNextChangeIsNeverPastThePageTurn` giữ lại trường hợp CI trên macOS tìm ra). Bước của các cycle đang hiện được tìm
  một lần mỗi frame đã layout (`Measured.cycling`), và flipbook một trang không xin gì.
- **Painter vẽ, vừa khít trong box.** `Stage.Layer` của overlay mang trang hiện tại (`Stage.Page`: số thứ tự và hình),
  vẽ sau box và các con của nó, trước shimmer, căn giữa và co cho vừa (`Layout.fit`). `Headless.dump` ghi `frame=i`
  trên dòng `layer` của box và `frames=n` trên node của nó.
- **`lotus.kit.Spinners`**: bảy kiểu là các hàm thuần theo một thời điểm trong vòng của chúng, lấy mẫu thành các
  frame vuông 16 đơn vị bằng một màu và các sắc nhạt hơn của màu đó: `ORBIT` (bốn chấm xoay vòng, to và đậm hơn khi
  lên gần đỉnh), `SPARKLE`, `WAVE`, `EQUALIZER`, `MOON`, `BRAILLE` và `BLOB`. Chu kỳ của chúng nằm trong
  `lotus.kit.Motion`. Các frame được nhớ theo kiểu và màu (32 mục), nên mọi view đưa cho runtime cùng một instance.
  `Kit.spinner(kind, size, color)` là box đó, một `PROGRESS` tên "Loading" như vòng xoay.
- **Setting `agent.spinner` của Lotuspad** (trang Agent, mục Conversation): một kiểu, `ring` (vòng xoay cũ, màu
  nhạt), hoặc `random`; mặc định là `orbit`. Icon lấy màu primary của look. `random` chọn kiểu theo id của session và
  vị trí request của lượt (`GitAiSettings.spinner`, chỉ đọc ngược tới request đó), nên giữ nguyên suốt một lượt và đổi
  ở lượt sau, không cần lưu trạng thái.

## Hệ quả

- Một dấu hiệu làm việc bằng hình tốn một lần parse các path (cache path của painter) và một frame mỗi trang, không
  phải mỗi lần làm tươi. Trên dòng đang làm, nhãn vẫn shimmer, nên cửa sổ vẫn vẽ ở mỗi lần làm tươi khi agent làm việc
  (`SpinBench` trong `docs/research/stability.vi.md`).
- Một icon chờ mới là một hàm trong `Spinners` và chu kỳ của nó trong `Motion`; setting liệt kê mọi kiểu.
- Luật: `StageLawsTest` (trang tuần hoàn, giữ tới lần đổi kế tiếp, giống nhau cho hai flipbook, hình đầu khi giảm
  chuyển động), `StageTest` (chỉ có flipbook: frame kế tiếp là lần đổi trang kế tiếp), `LayerPaintTest` (trang của thời
  điểm đó được vẽ trong box), `SpinnersTest`, `GitAiSettingsLawsTest` (kiểu được chọn, vòng xoay, random giữ nguyên
  suốt một lượt).
