---
name: java-types-generics
description: Quy tắc về generics, enum, sealed hierarchy và pattern matching cho lotus-ui, rút từ Effective Java (bản 3) chương 5, 6 cộng Java 25. Dùng khi viết kiểu generic, wildcard, enum, cây kiểu sealed, switch trên kiểu, hoặc annotation. Từ khoá - generics, PECS, wildcard, raw type, enum, EnumSet, EnumMap, sealed, record pattern, switch.
---

# Kiểu, generics, enum (Effective Java ch.5, 6 + Java 25)

## Generics

| Quy tắc | Item | Cách làm |
|---|---|---|
| Không raw type | 26 | `List<Node>`, không bao giờ `List` |
| Không bỏ qua unchecked warning | 27 | Sửa tận gốc; nếu chắc chắn an toàn thì `@SuppressWarnings` ở phạm vi hẹp nhất kèm comment lý do |
| List hơn mảng | 28 | Mảng covariant, kiểm tra lúc runtime; generics kiểm tra lúc compile |
| Ưu tiên kiểu và method generic | 29–30 | `static <T> Result<T> ok(T value)` |
| **PECS**: Producer `extends`, Consumer `super` | 31 | Xem dưới |
| Generics + varargs cẩn thận | 32 | `@SafeVarargs` chỉ trên method `static`/`final`/`private` không ghi vào mảng |

PECS trong lotus-ui:
```java
// handler TIÊU THỤ event  → super
Node onClick(Consumer<? super ClickEvent> handler);
// danh sách SẢN XUẤT node → extends
static Node column(List<? extends Node> children);
// so sánh
static <T extends Comparable<? super T>> T max(List<? extends T> xs);
```
Kiểu trả về **không** dùng wildcard.

## Enum

| Quy tắc | Item | Cách làm |
|---|---|---|
| Enum thay hằng số `int` | 34 | `enum Align { START, CENTER, END, STRETCH }` |
| Không dùng `ordinal()` | 35 | Thêm field riêng nếu cần số |
| `EnumSet` thay bit field | 36 | `EnumSet<Modifier> mods` cho Shift, Ctrl, Alt, Meta |
| `EnumMap` thay mảng đánh chỉ số theo ordinal | 37 | `EnumMap<Edge, Float>` |
| Enum mở rộng được → interface | 38 | Chỉ khi thật sự cần cho bên thứ ba |
| Annotation hơn quy ước đặt tên | 39 | |
| Luôn `@Override` | 40 | |

## Sealed hierarchy (Item 23, bản Java 25)

Tập kiểu đóng = `sealed interface` + `record` + `switch` vét cạn. Đây là ADT của FP (xem `fp-in-java`).

```java
public sealed interface Node permits Box, Text, Image, Spacer {}

static Size measure(Node node, Constraints c) {
    return switch (node) {
        case Box(var children, var padding) -> measureBox(children, padding, c);
        case Text t                         -> measureText(t, c);
        case Image(var src, var fit)        -> measureImage(src, fit, c);
        case Spacer _                       -> Size.ZERO;
    };
}
```

- **Không có nhánh `default`** khi switch trên kiểu sealed: thêm kiểu mới thì compiler báo mọi chỗ cần sửa.
- Dùng record pattern để tách field; `_` cho phần không dùng.
- Guard bằng `when`: `case Text t when t.content().isEmpty() -> Size.ZERO;`

## Checklist review

- [ ] Không raw type, không unchecked warning bị nuốt im lặng.
- [ ] Tham số generic theo PECS; kiểu trả về không có wildcard.
- [ ] Không `ordinal()`, không bit field `int`.
- [ ] Switch trên kiểu sealed không có `default`.
