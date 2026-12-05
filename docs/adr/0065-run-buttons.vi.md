# 65. Nút chạy

> Bản đọc tiếng Việt của [0065-run-buttons.md](0065-run-buttons.md). Sửa cả hai trong cùng một commit.

- **Ngày:** 2026-12-05
- **Trạng thái:** Chấp nhận
- **Bối cảnh:** Muốn chạy một chương trình hay một test thì phải gõ lệnh trong terminal, hoặc chọn một task cho cả project từ Run Task.

## Quyết định

**Trong framework.** Editor nhận các nút trong gutter: `editor.gutterButtons(List<GutterButton<M>>)` (`lotus.api.GutterButton(line, icon, color, onPress)`, trong `Node.Editor.Inline`). Nút được vẽ đè lên số dòng của dòng đó, canh phải tại chỗ các số kết thúc, rộng bằng hai chữ số hoặc bằng chiều cao một dòng, lấy giá trị lớn hơn; số của dòng đó không được vẽ. Nhờ vậy text không bao giờ dịch chuyển khi nút xuất hiện hay biến mất, giống gutter mark. Bấm vào nút sẽ gửi message của nó (`Interaction.inlinePress`); con trỏ chuột trên nút là hình bàn tay và làm nút sáng lên; bấm bên cạnh nút vẫn là bấm vào gutter như trước. Nút trên dòng bị fold che, nằm sau dòng cuối, hoặc trong editor không có số dòng thì không được vẽ. `Interaction.GutterView.buttons` đưa chúng tới painter (`GutterIcon`).

**Trong Lotuspad.** `Runnables.find` đọc text của tệp theo ngôn ngữ để tìm những gì chạy được, mỗi cái có dòng, loại (`MAIN`, `TEST`, `SUITE`), tên, chủ sở hữu và package:

- Java: `main(String[])` tĩnh hoặc `main()` instance như Java 25 cho phép; test JUnit và jqwik (`@Test`, `@Example`, `@Property`, `@ParameterizedTest`, `@RepeatedTest`, `@TestFactory`, `@TestTemplate`) theo sau là method của chúng; class có test là một suite. Chuỗi và comment được xoá trắng trước, dấu ngoặc nhọn cho biết độ sâu.
- Kotlin: `fun main` và các hàm `@Test`, kể cả tên trong dấu backtick.
- Python: khối `__main__`, các hàm `test_`, các class `Test`.
- Go: `func main` trong `package main`, và `TestX(t *testing.T)`.
- Rust: `fn main` và các hàm `#[test]` (hoặc `#[x::test]`).
- JavaScript và TypeScript: `test`, `it` và `describe` có tên là chuỗi literal.

Kết quả được cache theo instance của text (`Runnables.cached`), nên một view vẽ mỗi frame chỉ đọc một text một lần. Mỗi dòng có một nút play màu success của theme trong editor đang focus (mỗi dòng một nút). Cài đặt `gutter.runnables` (Editor › Gutter, mặc định bật) để tắt chúng.

Bấm nút sẽ gửi `Runnables.Run`. Một command đọc build quanh tệp, từ thư mục của tệp lên tới project (`Runnables.project`). Thư mục gốc và module gần nhất của Maven, và của Gradle, cùng wrapper của chúng, được tìm trước; rồi tới Cargo, `go.mod` và `package.json` (đọc cả text). Sau đó hàm thuần `Runnables.plan` cho ra tiêu đề tab, thư mục và lệnh:

- Maven: `mvn -q [-pl module -am] test '-Dtest=Class#method' -Dsurefire.failIfNoSpecifiedTests=false`; một main được compile rồi chạy bằng `exec:java -Dexec.mainClass=…`.
- Gradle: `[:module:]test --tests pkg.Class.method`, và `run` cho một main.
- Không có build: source launcher của Java cho một main Java. Test JVM không có build thì không lập được lệnh, và sẽ báo như vậy.
- pytest `file::Class::test`; `go run` và `go test -run '^Name$' ./dir`; `cargo run [--bin x]` và `cargo test name`; Vitest, Jest hoặc `node --test` tuỳ theo `package.json` nhắc tới cái nào.

Mọi tên đều được đặt trong nháy bằng `Tasks.quote`. Lệnh chạy trong một tab terminal mới (`Terminals.Run`) và được giữ làm task gần nhất, nên Rerun Last Task chạy lại nó.

**Khi đang chạy.** Màn hình của một lệnh bắt đầu bằng thư mục nó chạy trong đó (home viết là `~`, mờ) và dòng lệnh sau `$`, đậm, bỏ lớp bọc `-lc` của shell (`Terminals.header`), và kết thúc bằng "Process finished with exit code N" (`Terminals.footer`); `Consoles.run` ghi cả hai vào màn hình, nên chúng cuộn và copy được cùng output. Tab của nó có vòng xoay (`Kit.tabSpinner`) và thanh của nó ghi Running cùng nút Stop (`Terminals.Stop`, dừng chương trình và giữ tab); tab của một lệnh giữ tiêu đề nó được chạy với, dù chương trình đặt tiêu đề gì. Nút gutter của lần chạy thành ô vuông dừng màu destructive khi có một tab đang chạy mang tiêu đề của lần chạy đó (`Runnables.title`), và bấm vào thì dừng nó; khi nó kết thúc, nút play quay lại. Mọi task chạy trong tab terminal đều có cùng header, vòng xoay và Stop.

Luật trong `GutterButtonsTest` (nút đứng trên số dòng của nó, bấm vào gửi message của nó, text không dịch chuyển) và `RunnablesLawsTest` (test của một class Java đúng bằng các method có annotation, theo thứ tự, và class là một suite khi có test; dòng của mọi runnable đều chứa tên của nó; lệnh test Maven nêu tên class và method); headless trong `RunnablesTest` (nút dừng chính lần chạy của nó) và `TerminalsTest` (header, footer, Running, Stop).
