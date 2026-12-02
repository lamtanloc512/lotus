# lotus-ui

> Bản tiếng Việt để đọc. Agent dùng [CLAUDE.md](CLAUDE.md) (tiếng Anh). Sửa bản nào thì sửa cả bản kia trong cùng commit.

Framework UI khai báo cho Java 25: giao diện là hàm thuần của state, vẽ bằng GPU, chạy trên macOS, Windows và Linux.

## Quy tắc bắt buộc

1. **Java 25**, không dùng tính năng preview.
2. **Dùng skill trước khi viết code.** Mọi thiết kế mới bắt đầu bằng `paradigm-choice`, rồi nạp skill theo việc:

   | Việc | Skill |
   |---|---|
   | Tạo kiểu, module hoặc API mới | `paradigm-choice` (luôn luôn, trước tiên) |
   | View, handler, key, runtime, frame, animation, input, host headless | `ui-architecture` |
   | Class, record, factory, builder, method công khai | `java-api-design` |
   | Generics, enum, sealed hierarchy, switch trên kiểu | `java-types-generics` |
   | Exception, Result, đa luồng, lưu dữ liệu | `java-errors-concurrency` |
   | ADT, hàm thuần, Result, Cmd, Model-Update-View | `fp-in-java` |
   | Combinator, luật, monoid, property test | `fp-algebraic-design` |

3. **Lõi FP, vỏ OOP.** `update`, `view`, `layout`, `diff` là hàm thuần. Tài nguyên native và event loop là object đóng gói.
4. **Mỗi luật có một property test** (jqwik). Code lõi không merge nếu thiếu test.
5. Khi review, chạy checklist ở cuối mỗi skill liên quan.
6. **Tài liệu song ngữ.** `SKILL.md`, `CLAUDE.md`, `README.md` và `docs/**/*.md` viết bằng tiếng Anh (agent đọc). Mỗi file có bản tiếng Việt để đọc nằm cạnh (`*.vi.md`). Sửa bản nào thì sửa cả bản kia trong cùng commit.

## Quyết định (2026-12-02, xem `docs/research/gpui-rune.vi.md`)

- Hỗ trợ cả hai kiểu handler: hàm `S -> S` (`Program.simple`) và `Msg` + `update` (`Program.of`).
- Layout: tự viết tập con flexbox bằng Java thuần, nằm trong `lotus.core`.
- Renderer: dùng Skia qua Skija trước, đặt sau interface `lotus.render`.
- Animation: một module thuần riêng, `lotus.motion`.
- Design system (2026-12-02): giao diện mặc định của bộ component Auvyx trong `auvyx-kits`, nằm ở `lotus.kit`. View chỉ dùng token và component của nó. Font thuộc về theme: font Auvyx đóng gói hoặc font của nền tảng.
- Hàng co các con bị tràn như `flex-shrink: 1` của CSS, không bao giờ dưới min-content.

## Module

| Module | Vai trò | Kiểu | Trạng thái |
|---|---|---|---|
| `lotus.api` | `Node`, `Ui`, `Style`, `Cmd`, `Next`, `Program`, `Result`: kiểu công khai | FP | đã có |
| `lotus.motion` | Spring, track, `Live<T>` | FP | dự kiến |
| `lotus.core` | Layout flexbox, hit-test, xuất cây, host headless (đã có); diff theo key, state machine, runtime có cửa sổ (dự kiến) | FP lõi + runtime OOP | có một phần |
| `lotus.kit` | Design system Auvyx: token `Theme`, thang chữ `Type`, component `Kit`, font đóng gói (OFL, xem `lotus-kit/NOTICE`) | FP | đã có |
| `lotus.render` | Skia (Skija 0.143.18): đo chữ, vẽ, chụp PNG | OOP, mutation cục bộ | đã có |
| `lotus.examples` | App mẫu (counter, agent panel) và `Gallery` render chúng ra PNG | View FP | đã có |
| `lotus.platform` | Service interface: cửa sổ, input, IME, accessibility | OOP | dự kiến |
| `lotus.platform.{macos,windows,linux}` | Provider cho từng hệ điều hành | OOP | dự kiến |

`lotus.api`, `lotus.motion` và `lotus.core` chỉ được `requires java.base` (và lẫn nhau).

## Build

Maven 3.9 với JDK 25 trên `JAVA_HOME`. Setup script của môi trường cloud `lotus-ui` cài Temurin 25 vào `/opt/jdk-25`:

```bash
JAVA_HOME=/opt/jdk-25 mvn -q verify
```

Trên Linux, Skia cần `libEGL.so.1` (`apt-get install -y libegl1`). Render các ví dụ ra PNG sau khi chạy `mvn -q install -DskipTests`:

```bash
mvn -q -pl lotus-examples dependency:build-classpath -Dmdep.outputFile=target/cp.txt
```

```bash
/opt/jdk-25/bin/java --enable-native-access=ALL-UNNAMED -cp "lotus-examples/target/classes:$(cat lotus-examples/target/cp.txt)" lotus.examples.Gallery target/gallery
```

Xem các file PNG trước khi coi một thay đổi UI là xong.

Mỗi module Maven là một module JPMS (`src/main/java/module-info.java`). Test dùng JUnit 5, jqwik và AssertJ, chạy trên class path.

## Làm việc với repo

Trước mỗi việc: `git fetch origin main` và làm trên code mới nhất. Trước khi push, fetch lại; nếu main đã đổi thì rebase.
