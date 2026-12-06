<p align="center">
  <img src="lotus-pad/packaging/macos/Lotuspad-1024.png" width="112" alt="Biểu tượng của Lotuspad">
</p>

<h1 align="center">Lotus</h1>

<p align="center">
  <b>Framework UI khai báo cho Java 25, vẽ bằng GPU.</b><br>
  Và <b>Lotuspad</b>, trình soạn thảo có agent viết code, được làm bằng chính nó.
</p>

<p align="center">
  <a href="https://github.com/lamtanloc512/lotus-ui/actions/workflows/ci.yml"><img src="https://github.com/lamtanloc512/lotus-ui/actions/workflows/ci.yml/badge.svg" alt="CI"></a>
  <img src="https://img.shields.io/badge/Java-25-E76F00?logo=openjdk&logoColor=white" alt="Java 25">
  <img src="https://img.shields.io/badge/Skia-GPU-4285F4" alt="Skia trên GPU">
  <img src="https://img.shields.io/badge/macOS%20%C2%B7%20Windows%20%C2%B7%20Linux-lightgrey" alt="macOS, Windows, Linux">
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-Apache--2.0-blue" alt="Apache-2.0"></a>
</p>

<p align="center">
  <a href="#lotuspad">Lotuspad</a> ·
  <a href="#cài-đặt">Cài đặt</a> ·
  <a href="#framework-lotus">Framework</a> ·
  <a href="#kiến-trúc">Kiến trúc</a> ·
  <a href="#tài-liệu">Tài liệu</a> ·
  <a href="https://lotus.auvyx.org/">Website</a> ·
  <a href="README.md">English</a>
</p>

![Lotuspad: agent đang làm việc, với kế hoạch, thẻ công cụ, hai agent con, một diff và các thay đổi của phiên](docs/images/lotuspad-agent-dark.png)

## Lotuspad

**Trình soạn thảo code mà agent là màn hình chính.** Bạn yêu cầu; agent lập kế hoạch, đọc, sửa file và chạy lệnh
trong thư mục của bạn. Mọi thay đổi hiện thành diff để bạn nhận hay bỏ từng đoạn, và mỗi yêu cầu có một điểm khôi
phục để quay lại. Bên cạnh là một trình soạn thảo thật, có language server, git, terminal và hơn thế. Không có
Electron, không có web view. Lotuspad là Java thuần, Skia vẽ trên GPU, chạy trong cửa sổ gốc của hệ điều hành.

<p align="center">
  <img src="docs/images/lotuspad-editor-dark.png" alt="Trình soạn thảo mở Retry.java, cây thư mục, vạch diff và cuộc trò chuyện bên cạnh code" width="49%">
  <img src="docs/images/lotuspad-agent-light.png" alt="Màn hình agent với giao diện Light Modern" width="49%">
</p>

| Phần | Có gì |
|---|---|
| 🤖 **Agent** | Bốn chế độ Plan, Ask, Edits và Auto, có thẻ xin phép và quy tắc "luôn cho phép" theo lệnh, mẫu file, host hoặc công cụ MCP. Điểm khôi phục và quay lui, gộp ba chiều với những gì bạn tự sửa. Duyệt từng đoạn thay đổi. Còn có nén hội thoại, xếp hàng yêu cầu, agent con, lệnh gạch chéo, skill, hook, máy chủ MCP và `AGENTS.md`/`CLAUDE.md`. |
| 🔌 **Model của bạn** | API của Anthropic; **Claude Code** với gói Claude của bạn; **Codex** với gói ChatGPT của bạn; mọi dịch vụ tương thích OpenAI (OpenRouter, OpenCode Zen, DeepSeek, Groq, Ollama, LM Studio). Menu model có tìm kiếm, model dùng gần đây và mức effort, cùng một vòng tròn cho biết cửa sổ ngữ cảnh đã đầy bao nhiêu. |
| ✍️ **Soạn thảo** | Bộ đệm rope không giới hạn kích thước. Nhiều con trỏ, ngắt dòng mềm, gập code, minimap và chia khung. Tìm và thay cả dự án, chọn bảng mã, `.editorconfig`, định dạng khi lưu, tự lưu và giữ file chưa lưu khi thoát. Sửa tại chỗ bằng ⌘K và đoán trước phần còn lại của dòng. |
| 🧠 **Hiểu code** | LSP: gợi ý, thẻ hover, đến định nghĩa và các lệnh cùng họ, tham chiếu, cây lời gọi, đổi tên, sửa nhanh, ký hiệu, định dạng, và ⌘-click lên tên. Mã nguồn thư viện mở ở chế độ chỉ đọc, dịch ngược khi cần. Lotuspad tự tải và cập nhật server cho Java, Scala và Kotlin. |
| 🌿 **Git** | Vạch diff ở lề, trạng thái trong cây thư mục, stage và bỏ thay đổi theo từng đoạn, commit, nhánh và worktree, blame trên dòng có con trỏ, permalink. Cả một phiên có thể được duyệt, commit và mở thành pull request. |
| 🖥️ **Terminal và tác vụ** | Terminal trên pseudo-terminal thật (qua Foreign Function API của Java, không có mã native nào của riêng dự án). Tác vụ đọc từ `package.json`, Maven, Gradle, make, Cargo, Go và pytest. |
| 🎨 **Giao diện** | Mặc định là Light và Dark Modern của VS Code; ngoài ra có Light+, Dark+, Lotus Light, Lotus Dark, và mọi theme VS Code hay TextMate bạn nhập vào. Các luật về độ tương phản giữ chữ ở mức 4.5:1. |
| ⌨️ **Ở mọi nơi** | Bảng lệnh và sơ đồ phím sửa được. Agent cũng chạy từ terminal (`lotus-agent "sửa test đang hỏng"`), và `lotus-agent acp` phục vụ các trình soạn thảo nói Agent Client Protocol. |

Xem thêm ở [Lotuspad chi tiết](docs/guide/lotuspad.vi.md).

## Cài đặt

Lotuspad đang ở giai đoạn beta công khai; 0.1.2 là bản beta mới nhất. Tải bản cho máy của bạn ở
[bản phát hành mới nhất](https://github.com/lamtanloc512/lotus-ui/releases) (bản beta được GitHub đánh dấu *Pre-release*).
Mỗi bản mang sẵn Java runtime riêng, nên không cần cài gì thêm. Gặp lỗi gì thì báo ở
[Issues](https://github.com/lamtanloc512/lotus-ui/issues).

| Nền tảng | File | Lần mở đầu tiên |
|---|---|---|
| **macOS** 12+ (Apple silicon hoặc Intel) | `Lotuspad-0.1.2-macos-arm64.zip` hoặc `-macos-x64.zip` | Chưa được ký. Kéo vào Applications, rồi chạy `xattr -dr com.apple.quarantine /Applications/Lotuspad.app` một lần. |
| **Linux** (x86_64 hoặc aarch64) | `Lotuspad-0.1.2-linux-x86_64.AppImage` hoặc `-linux-aarch64.AppImage` | `chmod +x Lotuspad-*.AppImage`, rồi chạy nó. Cần OpenGL và EGL, máy desktop nào cũng có. `./Lotuspad-*.AppImage agent …` chạy agent. |
| **Windows** x64 (bản xem trước) | `Lotuspad-0.1.2-windows-x64.zip` | Giải nén và chạy `Lotuspad.exe`. SmartScreen hỏi một lần: *More info › Run anyway*. Panel terminal còn chờ ConPTY. |

Lotuspad theo chế độ sáng hay tối của hệ thống. `--dark` hoặc `--light` để chọn khác.

<details>
<summary><b>Build từ mã nguồn</b></summary>

Cần JDK 25 và Maven 3.9. Trên Linux, Skia cần thêm `libegl1`.

```bash
mvn -q install -DskipTests
```

```bash
mvn -q -pl lotus-pad dependency:build-classpath -Dmdep.outputFile=target/cp.txt
```

```bash
java --enable-native-access=ALL-UNNAMED -cp "lotus-pad/target/classes:$(cat lotus-pad/target/cp.txt)" lotus.pad.Lotuspad .
```

Để tự đóng gói, chạy một trong các lệnh sau sau khi `mvn -q install -DskipTests`:

```bash
lotus-pad/packaging/macos/build-app.sh arm64 target/dist      # hoặc x64; trên Mac cùng CPU thì có cả AOT cache
```

```bash
lotus-pad/packaging/linux/build-appimage.sh target/dist        # trên Linux; cần appimagetool
```

```bash
lotus-pad/packaging/windows/build-windows.sh target/dist       # trên Windows, trong Git Bash
```

[Workflow phát hành](.github/workflows/release.yml) build cả năm file cho mỗi tag `v*`.
</details>

## Framework Lotus

Lotus là thứ làm nên Lotuspad, và bạn có thể dùng nó để làm app của riêng mình. **Giao diện là một hàm thuần của
trạng thái.** Một chương trình gồm model, hàm `view` trả về cây node, và hàm `update` trả về model kế tiếp cùng các
hiệu ứng dưới dạng dữ liệu. Lotus dàn trang cây bằng flexbox của riêng nó và vẽ bằng Skia: trên Metal, Direct3D 12
hoặc OpenGL khi có cửa sổ, hoặc trên CPU khi không có.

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

Mở nó trong cửa sổ, hoặc điều khiển nó không cần cửa sổ trong test. Cả hai chạy cùng một vòng lặp:

```java
try (var text = SkiaText.inter()) {
    Desktop.run(COUNTER, WindowOptions.of("Counter", Size.of(400, 300)), text);
}
```

```java
var app = Headless.start(COUNTER, Size.of(400, 300));
app.press("+").frame();
// cây đã dàn trang dưới dạng chữ (Snapshot.png cho ra điểm ảnh)
assertThat(app.dump()).contains("text \"Count: 1\"");
```

<p align="center">
  <img src="docs/images/agent-panel-dark.png" alt="Panel agent mẫu làm bằng lotus.kit, nền tối" width="49%">
  <img src="docs/images/agent-panel.png" alt="Cùng panel đó, nền sáng" width="49%">
</p>

**Vì sao chọn Lotus**

- **Lõi thuần, vỏ mỏng.** `update`, `view`, dàn trang và hit test là hàm thuần. Cửa sổ, font và vòng lặp sự kiện là
  những đối tượng duy nhất. Hiệu ứng (`Cmd`) là giá trị, được runtime chạy ngay hoặc trên virtual thread.
- **Test như một thư viện.** Host không cửa sổ cho phép test gõ phím, click, kéo, chờ animation, và đọc cây hoặc
  điểm ảnh. Mỗi luật có một property test bằng jqwik: dàn trang, style là monoid, mô hình văn bản, bộ đọc VT,
  diff, codec và nhiều nữa.
- **Xử lý văn bản thật sự.** Rope, nhiều vùng chọn, gõ qua IME, undo theo delta, ngắt dòng mềm và gập code. Đây
  chính là node editor mà Lotuspad dùng, với màu cú pháp theo scope TextMate và glyph không hinting, đặt ở vị trí
  lẻ điểm ảnh.
- **Có sẵn chuyển động.** Lò xo giải tích (`lotus.motion`) lo hover, chuyển tiếp, cuộn, và các hộp xuất hiện hay
  biến mất. Runtime làm animation; view chỉ nêu đích đến. Chế độ giảm chuyển động được tôn trọng.
- **Có sẵn hệ thống thiết kế.** `lotus.kit` có token, thang chữ, các control cùng một hình dạng và một bảng kích
  thước, icon Lucide, và giao diện đọc thẳng từ file theme của VS Code.
- **Java 25 thuần.** Module JPMS, record, sealed type và pattern matching. Không annotation processor, không mẹo
  reflection, không tính năng preview.

[Tham quan framework](docs/guide/framework.vi.md) nói về bàn phím và focus, cuộn, chuyển động, văn bản, hình ảnh,
terminal và host không cửa sổ.

## Kiến trúc

```mermaid
flowchart BT
    motion["lotus.motion<br/>lò xo, quỹ đạo"]
    api["lotus.api<br/>Node, Style, Cmd, Program"]
    core["lotus.core<br/>dàn trang, Interaction, headless, VT"]
    render["lotus.render<br/>Skia: chữ, vẽ, PNG"]
    kit["lotus.kit<br/>hệ thống thiết kế, giao diện"]
    desktop["lotus.desktop<br/>cửa sổ JWM, GPU"]
    process["lotus.process<br/>PTY và pipe"]
    git["lotus.git<br/>git dưới dạng giá trị"]
    agent["lotus.agent<br/>phiên, AgentScope, Codex, Claude Code"]
    pad["lotus.pad<br/>Lotuspad"]
    api --> motion
    core --> api
    kit --> api
    render --> core
    desktop --> render
    agent --> process
    pad --> desktop & kit & agent & git & process
```

| Module | Là gì |
|---|---|
| `lotus.api` | Các giá trị công khai: `Node`, `Ui`, `Style`, `Cmd`, `Program`, `Image`, `Cells`, `Cursor`. |
| `lotus.motion` | Lò xo giải tích và quỹ đạo giữ nguyên vị trí và vận tốc khi đổi đích. |
| `lotus.core` | Flexbox, hit test, in cây, vòng lặp Model-Update-View, máy trạng thái `Interaction` (chuột, focus, phím, văn bản, cuộn, chuyển động), host không cửa sổ, và bộ đọc VT cho terminal. Chỉ phụ thuộc `java.base`. |
| `lotus.render` | Skia qua Skija: chữ, vẽ, cache hình ảnh, chụp PNG. |
| `lotus.kit` | Hệ thống thiết kế: token theme, thang chữ, component, icon Lucide, theme VS Code và TextMate. |
| `lotus.desktop` | Cửa sổ gốc qua JWM, Skia trên Metal, Direct3D 12 hoặc OpenGL, và thanh menu macOS. |
| `lotus.process` | Tiến trình trên pseudo-terminal (FFM `posix_openpt` và `posix_spawn`) hoặc trên pipe. |
| `lotus.git` | Dòng lệnh git, đọc qua các định dạng cho máy: trạng thái, patch, vạch ở lề, blame. |
| `lotus.agent` | Mô hình phiên thuần và codec của nó; cầu nối tới AgentScope, Codex và Claude Code; một CLI và một server ACP. |
| `lotus.pad` | Lotuspad. |

Khoảng 72.000 dòng Java và 48.000 dòng test, trong hơn 250 file test.

## Tình trạng

Lotus và Lotuspad còn non trẻ (phiên bản 0.1), và API vẫn sẽ thay đổi. Lotuspad được làm trên macOS trước. Bản
Linux chạy được (đã kiểm tra trong cửa sổ X thật). Bản Windows là bản xem trước.

Tiếp theo: ConPTY cho terminal trên Windows, trợ năng, diff có khóa cho cây view, inlay hint và semantic token, và
bản build có chữ ký. Ghi chép nghiên cứu cho từng phần nằm ở [`docs/research`](docs/research).

## Tài liệu

- [Tham quan framework](docs/guide/framework.vi.md): view, phím, focus, cuộn, chuyển động, văn bản, host không cửa sổ.
- [Lotuspad chi tiết](docs/guide/lotuspad.vi.md): từng tính năng và nó nằm ở đâu.
- [Ghi chép nghiên cứu](docs/research): agent, backend Claude Code và Codex, git, PTY, mô hình văn bản, theme.
- [Skill thiết kế](.claude/skills): các quy tắc code tuân theo, chắt lọc từ *Effective Java* và *Functional
  Programming in Scala*, viết cho cả người đọc lẫn agent viết code.

Mỗi tài liệu có bản tiếng Anh và bản tiếng Việt (`*.vi.md`) nằm cạnh nhau.

## Đóng góp

Chào đón issue và pull request. [CONTRIBUTING.vi.md](CONTRIBUTING.vi.md) hướng dẫn cách build, chạy test và gửi
thay đổi. Để báo lỗ hổng bảo mật và biết agent được làm gì trên máy bạn, xem [SECURITY.vi.md](SECURITY.vi.md).

## Cảm hứng

Mô hình runtime của Lotus học từ hai dự án Rust.
[GPUI](https://www.gpui.rs), framework UI của trình soạn thảo [Zed](https://zed.dev), định hình cách điều phối bàn
phím qua ngữ cảnh phím và action, focus là một giá trị, hit test nằm giữa dàn trang và vẽ, và cache dàn trang.
[Rune](https://github.com/anomalyco/rune) định hình view là hàm bình thường trên cây có khóa, handler xếp hàng giữa
các frame, animation bằng quỹ đạo lò xo không bao giờ chạy lại view, máy trạng thái tường minh, và host không cửa
sổ trước tiên. Trình soạn thảo của Lotuspad theo Zed ở vài chỗ: nhóm và thứ tự của menu văn bản, một số phím tắt,
language server tự tải và tự quản lý, và blame cạnh con trỏ.
[Laminar](https://laminar.dev), thư viện UI cho Scala.js, cùng thư viện stream Airstream của nó định hình bind và split:
một phần chỉ vẽ lại khi thứ nó đọc thay đổi, và các con được giữ theo key khi item của chúng không đổi. Cảm ơn cả ba
nhóm.

## Xây dựng trên

[Skia](https://skia.org) qua [Skija](https://github.com/HumbleUI/Skija) ·
[JWM](https://github.com/HumbleUI/JWM) · [AgentScope Java](https://github.com/agentscope-ai/agentscope-java) ·
[LSP4J](https://github.com/eclipse-lsp4j/lsp4j) · [jqwik](https://jqwik.net) ·
icon [Lucide](https://lucide.dev) · các theme mặc định của VS Code. Giấy phép của mọi thứ đi kèm nằm trong
[NOTICE](NOTICE).

## Giấy phép

[Apache License 2.0](LICENSE). Bản quyền 2026 thuộc lamtanloc512 và những người đóng góp cho Lotus.
