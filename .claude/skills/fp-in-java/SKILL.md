---
name: fp-in-java
description: Lập trình hàm trong Java 25 cho lotus-ui, rút từ Functional Programming in Scala (Red Book) phần 1 và phần 4. Dùng khi viết ADT, hàm thuần, Result/Option, xử lý lỗi không exception, laziness, state thuần, hiệu ứng dạng dữ liệu (Cmd), hoặc vòng Model-Update-View. Từ khoá - pure function, referential transparency, ADT, sealed record, Result, Optional, immutability, lazy, State, Cmd, effect, update view.
---

# FP trong Java (Red Book phần 1 và 4)

Chương trình = hàm thuần + mô tả hiệu ứng dưới dạng dữ liệu. Hiệu ứng chỉ chạy ở vỏ.

## 1. Hàm thuần (ch.1)

Một biểu thức là **referentially transparent** nếu thay nó bằng giá trị của nó thì chương trình không đổi.

Hàm thuần trong lotus-ui:
- Không đọc hoặc ghi field `static` mutable, không đọc đồng hồ, không sinh số ngẫu nhiên, không log, không I/O.
- Không sửa tham số; trả về giá trị mới.
- Cùng input luôn cho cùng output.

`update`, `view`, `layout`, `diff`, `measure` **phải** thuần. Cần thời gian hay số ngẫu nhiên thì truyền vào làm tham số, hoặc yêu cầu qua `Cmd`.

## 2. Đi theo kiểu dữ liệu (ch.2)

Viết signature trước; signature càng tổng quát thì càng ít cách cài đặt sai. Dùng `Function`, `BiFunction`, `Supplier`, `UnaryOperator` có sẵn (Effective Java Item 44).

## 3. ADT và cấu trúc bất biến (ch.3)

ADT = `sealed interface` + `record` (chi tiết cú pháp trong `java-types-generics`). Cây mới **chia sẻ** nhánh không đổi với cây cũ; vì record bất biến nên chia sẻ là an toàn, và `diff` có thể bỏ qua nhánh khi `old == new`.

Fold là vòng lặp vạn năng: viết `fold` một lần cho cây, rồi `count`, `find`, `collect` dựng trên nó.

## 4. Lỗi là giá trị (ch.4)

```java
public sealed interface Result<T> {
    record Ok<T>(T value) implements Result<T> {}
    record Err<T>(String message) implements Result<T> {}

    static <T> Result<T> ok(T value)          { return new Ok<>(value); }
    static <T> Result<T> err(String message)  { return new Err<>(message); }

    default <R> Result<R> map(Function<? super T, ? extends R> f) {
        return switch (this) {
            case Ok<T>(var v)  -> ok(f.apply(v));
            case Err<T>(var m) -> err(m);
        };
    }
    default <R> Result<R> flatMap(Function<? super T, ? extends Result<? extends R>> f) {
        return switch (this) {
            case Ok<T>(var v)  -> narrow(f.apply(v));
            case Err<T>(var m) -> err(m);
        };
    }
    @SuppressWarnings("unchecked") // Result bất biến và chỉ đọc T, nên upcast an toàn
    private static <R> Result<R> narrow(Result<? extends R> r) { return (Result<R>) r; }
}
```
- `Optional<T>`: chỉ khi "không có" không cần lý do, và chỉ ở kiểu trả về.
- `Result<T>`: khi cần lý do thất bại.
- Gom **nhiều** lỗi độc lập (validate form): dùng applicative, xem `fp-algebraic-design`.

## 5. Laziness (ch.5)

Tách *mô tả* khỏi *thực thi*. Dùng `Supplier<T>` hoặc `Stream` cho chuỗi có thể vô hạn. Trong lotus-ui: danh sách ảo chỉ dựng node cho phần đang hiện trên màn hình.

## 6. State thuần (ch.6)

State không bị sửa mà được thay bằng state mới:
```java
static Model update(Model model, Msg msg) { ... }   // (S, Msg) -> S
```
Cần sinh số ngẫu nhiên thì luồng seed qua state: `record Rng(long seed) { Pair<Integer, Rng> next() }`.

## 7. Hiệu ứng là dữ liệu (ch.13)

```java
public record Next<M>(M model, List<Cmd> commands) {}     // update trả về cả hai
static Next<Model> update(Model m, Msg msg) {
    return switch (msg) {
        case Load l   -> new Next<>(m.loading(), List.of(Cmd.http(l.url(), Loaded::new)));
        case Loaded r -> new Next<>(m.withData(r.body()), List.of());
    };
}
```
`update` chỉ **mô tả** lệnh; runtime (vỏ OOP) chạy lệnh trên virtual thread rồi gửi kết quả về thành `Msg`.

## 8. Mutation cục bộ (ch.14)

Được phép mutate bên trong một hàm (buffer, `StringBuilder`, mảng tạm) **nếu** không tham chiếu nào rò ra ngoài. Bên ngoài vẫn thấy hàm thuần. Đây là cách viết renderer và layout nhanh mà không phá lõi FP.

## 9. Stream sự kiện (ch.15)

Chuỗi sự kiện chuột, phím, resize là luồng giá trị; xử lý bằng hàm thuần `(State, Event) -> State` gom lại thành message trước khi vào `update`.

## Không làm

- Không dựng `Monad<F>`, `Functor<F>` trừu tượng: Java không có higher-kinded types.
- Không chuỗi stream lồng nhau khó đọc: vòng `for` rõ ràng tốt hơn (Effective Java Item 45).
- Không dùng thư viện FP nặng (Vavr) trong lõi; tự viết vài kiểu nhỏ đủ dùng.

## Checklist review

- [ ] `update`, `view`, `layout`, `diff` không có I/O, không đọc đồng hồ, không sửa tham số.
- [ ] Lỗi nghiệp vụ là `Result`, không phải exception.
- [ ] Mọi `Cmd` được runtime thực thi, không có nơi nào khác chạy hiệu ứng.
- [ ] Mutation (nếu có) không rò khỏi hàm hoặc object sở hữu nó.
