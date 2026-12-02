---
name: java-api-design
description: Quy tắc thiết kế class và API công khai cho lotus-ui, rút từ Effective Java (bản 3) chương 2, 4, 8. Dùng khi viết hoặc review class, record, interface, constructor, factory, builder, method công khai, hoặc khi quyết định export package. Từ khoá - public API, static factory, builder, immutability, composition, encapsulation, defensive copy, Optional.
---

# Thiết kế API (Effective Java ch.2, 4, 8)

API công khai là lời hứa vĩnh viễn: thêm vào thì dễ, rút lại thì không được. Mặc định mọi thứ **nhỏ, bất biến, đóng**.

## Tạo object

| Quy tắc | Item | Trong lotus-ui |
|---|---|---|
| Static factory thay constructor công khai | 1 | `Color.rgb(1, 2, 3)`, `Insets.of(8)`, `Node.text("Hi")` |
| Builder khi ≥ 4 tham số hoặc nhiều tham số tuỳ chọn | 2 | `TextStyle.builder().size(14).weight(BOLD).build()` |
| Class tiện ích: constructor `private` | 4 | `final class Layouts { private Layouts() {} }` |
| Inject phụ thuộc qua constructor, không `static` toàn cục | 5 | `Runtime(Platform platform, Clock clock)` |
| Không tạo object thừa trong vòng lặp nóng; tránh boxing | 6 | Cache `Pattern`, dùng `int`/`float` thay `Integer`/`Float` |
| Đóng tài nguyên bằng try-with-resources; không finalizer/cleaner làm cơ chế chính | 8–9 | `Surface`, `Font`, `Window` là `AutoCloseable` |

## Class và interface

| Quy tắc | Item | Cách làm |
|---|---|---|
| Thu hẹp quyền truy cập | 15 | Mặc định `private` hoặc package-private; chỉ `exports` package API trong `module-info` |
| Field không bao giờ `public` (trừ hằng số `static final` bất biến) | 16 | Dùng accessor hoặc record component |
| Bất biến là mặc định | 17 | `record`, hoặc `final class` + field `private final` + không setter |
| Composition hơn inheritance | 18 | Bọc và chuyển tiếp, không kế thừa class cụ thể |
| Cấm kế thừa nếu không thiết kế cho nó | 19 | Class `final` mặc định; constructor không gọi method có thể override |
| Interface hơn abstract class | 20 | Interface + `default` method; skeletal class nếu cần |
| Interface chỉ để định nghĩa kiểu | 22 | Không "constant interface" |
| Nested class là `static` | 24 | Inner class không static giữ tham chiếu ngầm, dễ rò bộ nhớ |

## Method

| Quy tắc | Item | Cách làm |
|---|---|---|
| Kiểm tra tham số ngay đầu method | 49 | `Objects.requireNonNull(x, "x")`; record kiểm tra trong compact constructor |
| Defensive copy: copy trước, kiểm tra sau | 50 | `List.copyOf(children)` trong constructor record |
| Tên rõ, ít tham số (≤ 4), ưu tiên interface làm kiểu tham số | 51 | Gom tham số liên quan thành record |
| Overload thận trọng | 52 | Không hai overload cùng số tham số mà kiểu có thể lẫn nhau |
| Không trả `null` cho collection | 54 | Trả `List.of()` |
| `Optional` chỉ cho giá trị trả về | 55 | Không dùng làm field, tham số, phần tử collection |
| Javadoc cho mọi thành phần công khai | 56 | Ghi tiền điều kiện, hậu điều kiện, luồng được gọi, có bất biến không |

## Java 25: dùng mặc định

- `record` cho mọi kiểu giá trị (thay Item 10–12 viết tay).
- Compact constructor để validate và defensive copy:
  ```java
  public record Box(List<Node> children, Insets padding) implements Node {
      public Box {
          children = List.copyOf(children);   // Item 50
          Objects.requireNonNull(padding, "padding");
      }
  }
  ```
- `var` cho biến cục bộ khi kiểu đã rõ từ vế phải.

## Checklist review

- [ ] Không có constructor công khai nào mà một static factory làm tốt hơn.
- [ ] Không có field `public` mutable, không setter trên kiểu giá trị.
- [ ] Class không `final` thì có lý do được ghi trong Javadoc.
- [ ] Collection nhận vào đã copy, collection trả ra không mutable.
- [ ] Không trả `null`; `Optional` chỉ ở kiểu trả về.
- [ ] Package mới không tự động bị `exports`.
