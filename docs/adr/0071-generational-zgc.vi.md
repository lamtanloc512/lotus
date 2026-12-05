# 71. ZGC thế hệ

> Bản đọc tiếng Việt của [0071-generational-zgc.md](0071-generational-zgc.md). Sửa bản này thì sửa bản kia trong cùng commit.

- **Ngày:** 2026-12-05
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Một lần dừng để dọn rác dừng mọi thread Java, kể cả render thread của [ADR 0070](0070-render-thread.vi.md), nên một lần dừng dài hơn một lần làm tươi (8,3 ms ở 120 Hz) là một frame cửa sổ bỏ lỡ, dù UI thread làm gì. Các app đóng gói chạy bộ dọn rác mặc định của JDK, G1, mà thời gian dừng cho thế hệ trẻ tăng theo heap. Skill `ui-architecture` đã yêu cầu ZGC thế hệ; chưa có gì bật nó.

## Quyết định

Mọi bản Lotuspad đóng gói chạy ZGC thế hệ (`-XX:+UseZGC`; trên JDK 25 ZGC chỉ còn chế độ thế hệ), có thời gian dừng dưới một mili giây dù heap lớn cỡ nào.

- **Ở đâu.** Launcher macOS (`lotus-pad/packaging/macos/build-app.sh`) và app image jpackage cho Linux và Windows (`app-image.sh`, `--java-options -XX:+UseZGC`). Command line `lotus-agent` giữ mặc định: nó không vẽ gì.
- **AOT cache được tạo với cùng bộ dọn rác.** JDK 25 từ chối cache tạo bằng bộ dọn rác khác ("Unable to use AOT cache"), nên `train-aot.sh` cũng chạy launcher với ZGC: trên macOS lệnh huấn luyện truyền `-XX:+UseZGC`, còn launcher của jpackage đọc nó từ cấu hình.
- **Cái giá.** Đo trên Mac dòng M với app đóng gói, mỗi bên ba lần mở sau một lần mở nóng máy, tới frame đầu: G1 có cache của nó 478 tới 575 ms, ZGC có cache của nó 561 tới 572 ms; cache ZGC 31 MB so với 39 MB. Khoảng 50 ms lúc mở app là cái giá cho những lần dừng không bao giờ làm mất frame.

- **Heap ở gần mức dữ liệu còn sống** (2026-12-05). Chỉ với `-XX:+UseZGC`, JVM có thể nới heap tới một phần tư bộ nhớ máy (12 GB trên Mac 48 GB), và ZGC giữ lại những gì đã cấp: Activity Monitor cho thấy Lotuspad dùng 2,5 tới 3,7 GB trong khi đối tượng còn sống sau một lần dọn đầy đủ chỉ 88 MB. Mọi launcher giờ truyền thêm `-Xmx4g` (trần), `-XX:SoftMaxHeapSize=768m` (ZGC dọn để giữ dưới mức này, chỉ vượt khi buộc phải) và `-XX:ZUncommitDelay=30` (bộ nhớ không dùng trong 30 giây được trả lại hệ thống). Đo với một bản sao `~/.lotuspad` thật và 246 lần resize bằng script: trước là 3.724 MB thường trú với heap 3.324 MB, sau là 1.089 MB với heap 768 MB; AOT cache tạo bằng ZGC vẫn nạp được với các cờ này.
