---
name: fp-algebraic-design
description: Thiết kế thư viện bằng đại số, combinator và luật cho lotus-ui, rút từ Functional Programming in Scala (Red Book) phần 2 và 3. Dùng khi thiết kế API ghép nối được (layout, style, animation, parser CSS), định nghĩa luật cho một kiểu, dùng monoid, gom nhiều lỗi, hoặc viết property-based test với jqwik. Từ khoá - combinator, algebra, laws, monoid, applicative, traverse, property-based testing, jqwik, parser combinator.
---

# Thiết kế bằng đại số (Red Book phần 2 và 3)

## 1. Thứ tự thiết kế (ch.7)

1. **Kiểu dữ liệu**: `Layout`, `Style`, `Animation`, `Parser<T>`.
2. **Vài phép nguyên thuỷ** (primitive): thường 3–5 cái.
3. **Luật** (law) mà các phép đó phải thoả.
4. Các **combinator** dẫn xuất, viết bằng phép nguyên thuỷ.
5. Cuối cùng mới **cài đặt**.

Ghi luật vào Javadoc của kiểu, rồi biến mỗi luật thành một property test.

## 2. Combinator (ch.9)

API tốt = ít phép nguyên thuỷ + nhiều cách ghép. Ví dụ layout:
```java
column(a, b, c).gap(8).padding(16)
row(icon, text).align(CENTER)
stack(background, content)
```
Mỗi combinator nhận giá trị và trả giá trị mới cùng kiểu, nên ghép vô hạn được.

## 3. Monoid (ch.10)

Monoid = `empty()` + `combine(a, b)` thoả:
- **Kết hợp**: `combine(combine(a, b), c) == combine(a, combine(b, c))`
- **Đơn vị**: `combine(empty(), a) == a == combine(a, empty())`

Ở đâu trong lotus-ui:
| Kiểu | `empty()` | `combine` |
|---|---|---|
| `Style` | không thuộc tính nào | thuộc tính của bên phải ghi đè bên trái |
| `Rect` vùng bẩn | rỗng | hợp hai vùng |
| `Insets` | 0 | cộng từng cạnh |
| `Cmd` | không làm gì | `batch(a, b)` |

Có tính kết hợp thì gộp được theo cây, song song, hoặc tăng dần. Nhờ vậy `Stream.reduce(empty, combine)` chạy `parallel()` đúng.

## 4. Monad, Applicative, Traverse (ch.11–12)

| Cần | Hình dạng | Ví dụ |
|---|---|---|
| Bước sau **phụ thuộc** kết quả bước trước | `flatMap` | Parse số rồi mới kiểm tra khoảng giá trị |
| Các bước **độc lập**, muốn gom **mọi** lỗi | `map2` / applicative | Validate form: báo cả 3 ô sai cùng lúc |
| Biến `List<Result<T>>` thành `Result<List<T>>` | `traverse` / `sequence` | Parse một danh sách giá trị CSS |

Java không có higher-kinded types: viết `map2`, `traverse` cụ thể cho từng kiểu cần dùng (`Result`, `Validation`), không trừu tượng hoá chung.

## 5. Property-based testing (ch.8) với jqwik

Test **tính chất** đúng với mọi input; thư viện tự sinh dữ liệu và rút gọn phản ví dụ.
```java
@Property
void styleCombineIsAssociative(@ForAll("styles") Style a, @ForAll("styles") Style b, @ForAll("styles") Style c) {
    assertThat(a.combine(b).combine(c)).isEqualTo(a.combine(b.combine(c)));
}

@Property
void diffThenPatchRebuildsTree(@ForAll("trees") Node before, @ForAll("trees") Node after) {
    assertThat(Patch.apply(before, Diff.of(before, after))).isEqualTo(after);
}
```
Tính chất bắt buộc phải có test:
- Luật monoid cho mọi monoid.
- `diff` rồi `patch` dựng lại đúng cây đích; `diff(x, x)` rỗng.
- Layout: con không bao giờ vượt khung cha khi có ràng buộc; đo hai lần cho cùng kết quả.
- Parser: `parse(print(x)) == x` (round-trip).

Viết generator (`@Provide Arbitrary<Node>`) có giới hạn độ sâu để cây không nổ.

## Checklist review

- [ ] Kiểu mới có luật ghi trong Javadoc.
- [ ] Mỗi luật có một `@Property` test.
- [ ] Combinator trả về giá trị mới cùng kiểu, không mutate.
- [ ] Phép gộp được dùng song song thì đã kiểm chứng tính kết hợp.
