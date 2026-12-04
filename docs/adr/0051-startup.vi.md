# 51. Khởi động

> Bản tiếng Anh cho agent: [0051-startup.md](0051-startup.md). Sửa cả hai trong cùng một commit.

- **Ngày:** 2026-12-04
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Xem [`startup.vi.md`](../research/startup.vi.md)

## Quyết định

thời gian khởi động được đo bằng các mốc, không đoán. `lotus.core.Startup.mark(what)` ghi `startup <ms> <what>` ra standard error khi có system property `lotus.startup`. Thời gian tính từ `lotus.startup.from` (đồng hồ của script khởi chạy, đơn vị mili giây), nếu không có thì tính từ lúc process bắt đầu; Linux chỉ biết thời điểm này chính xác đến giây. `lotus.startup=exit` còn thoát sau khung hình đầu tiên, để một script có thể chạy nhiều lần liên tiếp. Lotuspad đánh dấu `main`, `preferences read`, `search path`, `services made` và `fonts open`; host desktop đánh dấu `toolkit up`, `window made`, `program started`, `first layout` và `first frame`. Khi không đặt property, mỗi mốc chỉ tốn một lần kiểm tra chuỗi. Mọi thay đổi nhằm khởi động nhanh hơn đều được đo theo cách này: trung vị của nhiều lần chạy khi đĩa đã ấm, trước và sau thay đổi. Đòn bẩy đầu tiên là AOT cache của JDK: một lần chạy huấn luyện ghi nó bằng `-XX:AOTCacheOutput`, mỗi lần khởi chạy đọc nó bằng `-XX:AOTCache`. Nó đưa khung hình đầu tiên từ khoảng 940 ms xuống khoảng 525 ms. Sinh bảng lệnh và keymap lúc build hiện chưa đáng làm. Phần khởi tạo tĩnh của chính Lotuspad chỉ chiếm khoảng 40 ms trong số đó, và nó không dùng reflection, quét classpath hay proxy để một bước build có thể bỏ đi.
