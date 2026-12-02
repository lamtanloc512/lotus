# lotus-ui

Framework UI khai báo, vẽ bằng GPU, chạy trên mọi hệ điều hành, viết bằng Java 25.

[Read in English](README.md)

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

## Trạng thái

Giai đoạn thiết kế. Hiện có bộ quy tắc thiết kế trong [`.claude/skills/`](.claude/skills/), rút từ *Effective Java* (bản 3) và *Functional Programming in Scala*. Mỗi skill có `SKILL.md` tiếng Anh cho agent và `SKILL.vi.md` tiếng Việt để đọc (bảng dưới dẫn tới bản tiếng Việt):

| Skill | Nội dung |
|---|---|
| [`paradigm-choice`](.claude/skills/paradigm-choice/SKILL.vi.md) | Khi nào OOP, khi nào FP |
| [`ui-architecture`](.claude/skills/ui-architecture/SKILL.vi.md) | View, key, hiệu ứng, state machine, animation, frame, headless (học từ GPUI và Rune) |
| [`java-api-design`](.claude/skills/java-api-design/SKILL.vi.md) | Thiết kế class và API công khai |
| [`java-types-generics`](.claude/skills/java-types-generics/SKILL.vi.md) | Generics, enum, sealed hierarchy |
| [`java-errors-concurrency`](.claude/skills/java-errors-concurrency/SKILL.vi.md) | Lỗi, đa luồng, lưu dữ liệu |
| [`fp-in-java`](.claude/skills/fp-in-java/SKILL.vi.md) | Hàm thuần, ADT, Result, Cmd |
| [`fp-algebraic-design`](.claude/skills/fp-algebraic-design/SKILL.vi.md) | Combinator, luật, monoid, property test |
