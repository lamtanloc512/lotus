> Bản tiếng Việt để đọc. Agent dùng [SKILL.md](SKILL.md) (tiếng Anh). Sửa bản nào thì sửa cả bản kia.

# Kiến trúc UI (học từ GPUI và Rune)

> Bối cảnh và nguồn: [`docs/research/gpui-rune.vi.md`](../../../docs/research/gpui-rune.vi.md).

## 1. View và handler

View là hàm thuần `(S state, Ui<M> ui) -> Node<M>`. `M` là kiểu message mà handler sinh ra. `Ui<M>` là factory có kiểu, không giữ state: nó cố định `M` một lần để mọi lời gọi builder suy luận kiểu đúng.

Hai kiểu handler, đều thuần:

| Cỡ app | `M` | Handler | Update |
|---|---|---|---|
| Nhỏ | `Update<S>` (một hàm `S -> S`) | `ui.button("+", s -> s.withCount(s.count() + 1))` | `Program.simple(init, view)` áp dụng hàm đó |
| Lớn | `sealed interface Msg` của app | `ui.button("+", new Inc())` | `Program.of(init, view, update)` với `update(S, M) -> Next<S, M>` |

```java
static Node<Msg> view(Model m, Ui<Msg> ui) {
    return ui.column(
        ui.text("Count: " + m.count()).fontSize(24),
        ui.row(ui.button("-", new Dec()), ui.button("+", new Inc())).gap(8)
    ).gap(8).padding(16);
}
```

Handler được **xếp hàng** và áp dụng giữa các frame, không bao giờ chạy lúc đang dựng view. **Không có `notify()`**: state mới nghĩa là dựng lại.

## 2. Danh tính và key

- Danh tính = đường đi từ cha + key. Con tĩnh được nhận diện theo vị trí; con sinh từ collection **bắt buộc** có key.
- Cách duy nhất để dựng con từ collection là `ui.each(items, keyFn, rowFn)`, trả về `List<Keyed<M>>`. Factory của container nhận hoặc con tĩnh (varargs) hoặc danh sách có key, nên danh sách không có key sẽ không compile.
- Key trùng nhau giữa các anh em báo lỗi ngay khi tạo, exception ghi rõ key nào.
- State cục bộ của view (sau này) được gọi bằng key chuỗi tường minh trong phạm vi của nó, không bao giờ theo thứ tự gọi hay số dòng.

## 3. Hiệu ứng

`update` trả về `Next<S, M>`: state mới kèm một `Cmd<M>`. `Cmd` chỉ mô tả công việc; runtime chạy nó trên virtual thread và gửi kết quả về dưới dạng `M`. `Cmd` là monoid (`none()`, `batch`). Yêu cầu "mới nhất thắng" (tìm kiếm có debounce) là một biến thể `Cmd` bỏ các câu trả lời đã cũ.

## 4. State machine

Hành vi có chế độ hoặc pha (độ trễ hover, kéo, lặp khi giữ phím, gõ IME, thử lại) là một máy trạng thái tường minh:
- một `sealed interface State` mà mỗi record chỉ mang dữ liệu hợp lệ trong pha đó;
- một hàm thuần `step(State, Event) -> Step<State, Effect>` trả về hiệu ứng thay vì thực hiện;
- timer là sự kiện: state có hẹn giờ lưu token `Attempt`; câu trả lời mang attempt mà state không còn giữ thì không thay đổi gì.

Không dùng cụm boolean, field nullable và timestamp mà tổ hợp của chúng mới cho biết đang ở chế độ nào.

## 5. Animation không bao giờ đi qua code view

- `view` khai báo **đích** (màu, kích thước, vị trí). Runtime animate từ giá trị đang hiển thị tới đích bằng track lò xo giải tích trong `lotus.motion`.
- `Spring(duration, bounce)`: lấy được vị trí **và** vận tốc ở mọi thời điểm; đổi đích vẫn giữ vận tốc.
- Giá trị đổi mỗi frame (độ cuộn, độ kéo) là binding `Live<T>` do runtime đọc, không phải `view`.
- Không có gì animate ở lần gắn đầu tiên. Chế độ giảm chuyển động do runtime áp dụng.

## 6. Frame, dưới dạng kiểu

`view` → `Node` → `measure` → `Measured` → `apply` → `paint`. Mỗi pha chỉ nhận kiểu của pha trước, nên compiler ép đúng thứ tự.
- Layout là tập con flexbox tự viết bằng Java thuần trong `lotus.core` (không dùng engine layout native). Bề rộng đi từ trên xuống; chữ xuống dòng theo bề rộng được cấp.
- **Bẫy của hàng:** hàng không bao giờ co một con không có `grow`, nên `row(text(dài))` sẽ tràn thay vì xuống dòng. Đặt đoạn văn trong `column` (cột cấp bề rộng cho chữ), hoặc cho chữ hay box chứa nó `grow(1)`.
- Hit-test **sau** layout và **trước** paint, nên hover và con trỏ đúng ngay trong frame đó.
- Gom lô vẽ theo thứ tự z không gian (thứ tự = thứ tự lớn nhất đang chồng lên + 1).

## 7. Input và focus

- Bàn phím được phân giải thành **action** (record) qua keymap có key context; dispatch đi theo đường focus, pha capture đi xuống rồi pha bubble đi lên.
- Focus là một giá trị (`FocusHandle`), không phải cờ ẩn trong widget.

## 8. Headless trước

Mọi app chạy được không cần cửa sổ: đồng hồ ảo, xuất cây element, input viết sẵn, và (khi có `lotus.render`) render ra PNG. Test và agent kiểm chứng UI theo cách này. Một tính năng chưa xong nếu chưa quan sát được ở chế độ headless.

## 9. Quy tắc hiệu năng

- Không cấp phát trong frame ổn định ở đường nóng; tái dùng buffer (`MemorySegment` ngoài heap cho dữ liệu instance gửi GPU).
- Mọi cache có giới hạn cả số mục **và** số byte. Cache theo frame dùng hai thế hệ (hiện tại, trước) hoán đổi mỗi frame.
- Cửa sổ rảnh thì không vẽ gì. Không I/O file trên UI thread.
- Chạy với generational ZGC.

## 10. Module

| Module | Chứa | Phụ thuộc |
|---|---|---|
| `lotus.api` | `Node`, `Ui`, `Style`, `Cmd`, `Next`, `Program`, `Result` | `java.base` |
| `lotus.motion` | spring, track, `Live<T>` | `java.base` |
| `lotus.core` | runtime, diff theo key, layout flexbox, state machine, host headless | `lotus.api`, `lotus.motion` |
| `lotus.render` | renderer Skia (Skija) sau một interface | `lotus.core` |
| `lotus.platform*` | cửa sổ, input, IME, accessibility cho từng hệ điều hành | `lotus.core` |

## Checklist review

- [ ] View nhận `(state, ui)` và thuần; handler sinh giá trị `M` hoặc hàm `S -> S`.
- [ ] Con sinh từ collection đi qua `ui.each` kèm key.
- [ ] Không `notify`, không chạy lại `view` để animate.
- [ ] Chế độ là state machine có `step` thuần và attempt token.
- [ ] Hành vi mới thấy được trong host headless (xuất cây hoặc script).
