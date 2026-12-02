# lotus-ui

> Bản tiếng Việt để đọc. Agent dùng [CLAUDE.md](CLAUDE.md) (tiếng Anh). Sửa bản nào thì sửa cả bản kia trong cùng commit.

Framework UI khai báo cho Java 25: giao diện là hàm thuần của state, vẽ bằng GPU, chạy trên macOS, Windows và Linux.

## Quy tắc bắt buộc

1. **Java 25**, không dùng tính năng preview.
2. **Dùng skill trước khi viết code.** Mọi thiết kế mới bắt đầu bằng `paradigm-choice`, rồi nạp skill theo việc:

   | Việc | Skill |
   |---|---|
   | Tạo kiểu, module hoặc API mới | `paradigm-choice` (luôn luôn, trước tiên) |
   | Class, record, factory, builder, method công khai | `java-api-design` |
   | Generics, enum, sealed hierarchy, switch trên kiểu | `java-types-generics` |
   | Exception, Result, đa luồng, lưu dữ liệu | `java-errors-concurrency` |
   | ADT, hàm thuần, Result, Cmd, Model-Update-View | `fp-in-java` |
   | Combinator, luật, monoid, property test | `fp-algebraic-design` |

3. **Lõi FP, vỏ OOP.** `update`, `view`, `layout`, `diff` là hàm thuần. Tài nguyên native và event loop là object đóng gói.
4. **Mỗi luật có một property test** (jqwik). Code lõi không merge nếu thiếu test.
5. Khi review, chạy checklist ở cuối mỗi skill liên quan.
6. **Tài liệu song ngữ.** `SKILL.md`, `CLAUDE.md` và `README.md` viết bằng tiếng Anh (agent đọc). Mỗi file có bản tiếng Việt để đọc nằm cạnh (`SKILL.vi.md`, `CLAUDE.vi.md`, `README.vi.md`). Sửa bản nào thì sửa cả bản kia trong cùng commit.

## Module dự kiến

| Module | Vai trò | Kiểu |
|---|---|---|
| `lotus.api` | `Node`, `Msg`, `Cmd`, style: kiểu công khai | FP |
| `lotus.core` | Vòng Model-Update-View, layout, diff | FP lõi + runtime OOP |
| `lotus.render` | Vẽ bằng Skia | OOP, mutation cục bộ |
| `lotus.platform` | Service interface: cửa sổ, input, IME, accessibility | OOP |
| `lotus.platform.{macos,windows,linux}` | Provider cho từng hệ điều hành | OOP |

`lotus.api` và `lotus.core` chỉ được `requires java.base`.

## Làm việc với repo

Trước mỗi việc: `git fetch origin main` và làm trên code mới nhất. Trước khi push, fetch lại; nếu main đã đổi thì rebase.
