# lotus-ui

Framework UI khai báo, vẽ bằng GPU, chạy trên mọi hệ điều hành, viết bằng Java 25.

[Read in English](README.md)

![Agent panel theo theme sáng của Auvyx, render không cần cửa sổ](docs/images/agent-panel.png)

<p align="center"><img src="docs/images/agent-panel-dark.png" alt="Cùng panel đó theo theme tối của Auvyx" width="49%"> <img src="docs/images/counter.png" alt="Thẻ counter" width="49%"></p>

[`Gallery`](lotus-examples/src/main/java/lotus/examples/Gallery.java) render không cần cửa sổ (Skia chạy trên CPU, tỉ lệ 2x) theo **design system Auvyx** (`lotus.kit`): token mặc định của bộ component Auvyx, cả sáng lẫn tối, cùng các font Recursive, Cascadia Code và Bricolage Grotesque. View không tự đặt màu hay kích thước nào; panel tối là cùng code đó với `Theme.dark()`. Font là một phần của theme: `Theme.light().withFonts(Fonts.platform())` dùng font giao diện của hệ điều hành ([ví dụ](docs/images/agent-panel-platform-fonts.png)).

```java
record Model(int count) {}
sealed interface Msg permits Inc, Dec {}
record Inc() implements Msg {}
record Dec() implements Msg {}

static Next<Model, Msg> update(Model m, Msg msg) {
    return switch (msg) {
        case Inc _ -> Next.of(new Model(m.count() + 1));
        case Dec _ -> Next.of(new Model(m.count() - 1));
    };
}

static Node<Msg> view(Model m, Ui<Msg> ui) {
    return ui.column(
        ui.text("Count: " + m.count()).fontSize(24),
        ui.row(ui.button("-", new Dec()), ui.button("+", new Inc())).gap(8)
    ).gap(8).padding(16);
}

static final Program<Model, Msg> COUNTER = Program.of(new Model(0), Counter::view, Counter::update);
```

## Chạy thử không cần cửa sổ

```java
var app = Headless.start(COUNTER, Size.of(400, 300));
app.press("+").frame();
System.out.print(app.dump());
```
```
column [0,0 400x300] padding=16 gap=8
  text "Count: 1" [16,16 368x30] size=24
  row [16,54 368x17.5] gap=8
    row [16,54 7x17.5] onPress=Dec[]
      text "-" [16,54 7x17.5]
    row [31,54 7x17.5] onPress=Inc[]
      text "+" [31,54 7x17.5]
```

Build: `JAVA_HOME=/opt/jdk-25 mvn -q verify` (JDK 25, Maven 3.9).

## Trạng thái

Đã có và đã test: `lotus.api` (các kiểu giá trị), `lotus.core` (layout flexbox có kích thước cố định và grow, hit-test, xuất cây, host headless) và `lotus.render` (đoạn văn Skia có xuống dòng, cắt kèm dấu "…", khoảng cách dòng, giãn chữ; nền bo góc, viền và đổ bóng mềm; font đóng gói; chụp PNG) và `lotus.kit` (design system Auvyx: token, thang chữ, font, component); `lotus.examples` chứa các app mẫu. Hàng co các con như `flex-shrink` của CSS. Tiếp theo: animation và cửa sổ thật. Repo cũng chứa bộ quy tắc thiết kế trong [`.claude/skills/`](.claude/skills/), rút từ *Effective Java* (bản 3) và *Functional Programming in Scala*. Mỗi skill có `SKILL.md` tiếng Anh cho agent và `SKILL.vi.md` tiếng Việt để đọc (bảng dưới dẫn tới bản tiếng Việt):

| Skill | Nội dung |
|---|---|
| [`paradigm-choice`](.claude/skills/paradigm-choice/SKILL.vi.md) | Khi nào OOP, khi nào FP |
| [`ui-architecture`](.claude/skills/ui-architecture/SKILL.vi.md) | View, key, hiệu ứng, state machine, animation, frame, headless (học từ GPUI và Rune) |
| [`java-api-design`](.claude/skills/java-api-design/SKILL.vi.md) | Thiết kế class và API công khai |
| [`java-types-generics`](.claude/skills/java-types-generics/SKILL.vi.md) | Generics, enum, sealed hierarchy |
| [`java-errors-concurrency`](.claude/skills/java-errors-concurrency/SKILL.vi.md) | Lỗi, đa luồng, lưu dữ liệu |
| [`fp-in-java`](.claude/skills/fp-in-java/SKILL.vi.md) | Hàm thuần, ADT, Result, Cmd |
| [`fp-algebraic-design`](.claude/skills/fp-algebraic-design/SKILL.vi.md) | Combinator, luật, monoid, property test |
