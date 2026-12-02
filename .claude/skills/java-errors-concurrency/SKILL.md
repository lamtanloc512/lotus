---
name: java-errors-concurrency
description: Quy tắc xử lý lỗi, exception và đa luồng cho lotus-ui, rút từ Effective Java (bản 3) chương 10, 11, 12 cộng virtual threads của Java 25. Dùng khi ném hoặc bắt exception, chọn giữa exception và Result, viết code chạy trên nhiều luồng, executor, event loop, hoặc lưu dữ liệu. Từ khoá - exception, error handling, thread, UI thread, virtual thread, executor, synchronization, volatile, serialization.
---

# Lỗi và đa luồng (Effective Java ch.10, 11, 12)

## Exception hay Result?

| Loại lỗi | Dùng | Ví dụ |
|---|---|---|
| Lỗi lập trình (vi phạm tiền điều kiện) | Runtime exception chuẩn | `IllegalArgumentException`, `IllegalStateException`, `NullPointerException` |
| Lỗi nghiệp vụ, người dùng sửa được | `Result<T>` (xem `fp-in-java`) | Validate form, parse CSS sai |
| Lỗi I/O ở vỏ (file, mạng) | Bắt ở vỏ, biến thành message `Failed(...)` gửi vào `update` | Tải ảnh lỗi |
| Lỗi native không phục hồi được | Exception riêng của lotus, kèm cause | Không tạo được GPU context |

## Quy tắc exception

| Quy tắc | Item |
|---|---|
| Exception chỉ cho tình huống ngoại lệ, không điều khiển luồng | 69 |
| Checked cho lỗi phục hồi được, runtime cho lỗi lập trình; tránh checked không cần thiết | 70–71 |
| Ưu tiên exception chuẩn | 72 |
| Dịch exception cho đúng tầng, **luôn** giữ cause | 73 |
| Javadoc `@throws` cho mọi exception, kể cả unchecked | 74 |
| Message chứa dữ liệu gây lỗi: node nào, kích thước nào, giá trị nào | 75 |
| Failure atomicity: lỗi xảy ra thì object giữ nguyên trạng thái cũ | 76 |
| **Không bao giờ** `catch (...) {}` rỗng | 77 |

## Mô hình luồng của lotus-ui

- **Một UI thread** sở hữu cây UI, runtime state và mọi lời gọi native vẽ. Chỉ code trên UI thread mới được chạm vào chúng.
- **Virtual threads** cho `Cmd` (mạng, file, timer). Kết quả quay về UI thread dưới dạng message, không chạm trực tiếp vào state.
- Lõi thuần (`update`, `view`, `layout`, `diff`) không có khoá vì không có state chung.

## Quy tắc đa luồng

| Quy tắc | Item | Cách làm |
|---|---|---|
| Dữ liệu mutable dùng chung phải đồng bộ, cả đọc lẫn ghi | 78 | Tốt nhất là **không chia sẻ**: gửi message bất biến qua hàng đợi |
| Không gọi code lạ (callback người dùng) trong khối `synchronized` | 79 | Copy danh sách listener ra rồi gọi ngoài khoá |
| Executor thay `new Thread` | 80 | `Executors.newVirtualThreadPerTaskExecutor()` |
| Concurrency utilities thay `wait`/`notify` | 81 | `ConcurrentLinkedQueue`, `CompletableFuture`, `CountDownLatch` |
| Ghi rõ mức thread-safety trong Javadoc | 82 | "immutable", "thread-safe", "chỉ gọi trên UI thread" |
| Lazy init thận trọng | 83 | Holder class idiom cho field static |
| Không dựa vào bộ lập lịch luồng | 84 | Không `Thread.yield`, không busy-wait |

Virtual threads: không giữ `synchronized` quanh thao tác I/O dài (có thể ghim carrier thread trên một số phiên bản); dùng `ReentrantLock` nếu cần khoá quanh I/O.

## Lưu dữ liệu (ch.12)

Không dùng Java serialization (Item 85). State lưu xuống đĩa bằng JSON hoặc định dạng nhị phân tự định nghĩa, có số phiên bản.

## Checklist review

- [ ] Không catch rỗng, không nuốt cause.
- [ ] Message lỗi có đủ dữ liệu để tái hiện.
- [ ] Không object mutable nào được truy cập từ hai luồng mà không qua hàng đợi hoặc khoá.
- [ ] Callback người dùng không chạy trong khối `synchronized`.
- [ ] Javadoc ghi luồng được phép gọi.
