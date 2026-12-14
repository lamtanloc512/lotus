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
  <a href="#cách-hoạt-động">Cách hoạt động</a> ·
  <a href="#tài-liệu">Tài liệu</a> ·
  <a href="https://lotus.auvyx.org/">Website</a> ·
  <a href="README.md">English</a>
</p>

![Lotuspad trên macOS: panel thư mục, một file Java trong trình soạn thảo và một phiên agent bên phải](docs/images/mac-editor.webp)

## Lotuspad

**Trình soạn thảo code mà agent là màn hình chính.** Bạn yêu cầu; agent lập kế hoạch, đọc, sửa file và chạy lệnh
trong thư mục của bạn. Mọi thay đổi hiện thành diff để bạn nhận hay bỏ từng đoạn, và mỗi yêu cầu có một điểm khôi
phục để quay lại. Bên cạnh là một trình soạn thảo thật, có language server, git, terminal và hơn thế. Không có
Electron, không có web view. Lotuspad là Java thuần, Skia vẽ trên GPU, chạy trong cửa sổ gốc của hệ điều hành.

<p align="center">
  <img src="docs/images/mac-git.webp" alt="Trang Git, terminal dưới trình soạn thảo và agent bên phải" width="58%">
  <img src="docs/images/mac-review.webp" alt="Review thay đổi: diff của một phiên với bình luận trên một dòng gửi agent" width="40%">
</p>
<p align="center">
  <img src="docs/images/lotuspad-agent-dark.png" alt="Màn hình agent: kế hoạch, thẻ công cụ, hai agent con, một diff và các thay đổi của phiên" width="49%">
  <img src="docs/images/lotuspad-editor-light.png" alt="Trình soạn thảo mở Retry.java với Light Modern, vạch diff, màu git trong cây thư mục và cuộc trò chuyện bên cạnh code" width="49%">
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

0.1.7 là bản chính thức mới nhất. Tải bản cho máy của bạn ở
[trang phát hành](https://github.com/lamtanloc512/lotus-ui/releases).
Mỗi bản mang sẵn Java runtime riêng, nên không cần cài gì thêm. Gặp lỗi gì thì báo ở
[Issues](https://github.com/lamtanloc512/lotus-ui/issues).

| Nền tảng | File | Lần mở đầu tiên |
|---|---|---|
| **macOS** 12+ (Apple silicon hoặc Intel) | `Lotuspad-0.1.7-macos-arm64.zip` hoặc `-macos-x64.zip` | Từ 0.1.3 được ký bằng Developer ID và Apple notarize: kéo vào Applications rồi mở. Với 0.1.2 trở về trước, chưa ký, chạy `xattr -dr com.apple.quarantine /Applications/Lotuspad.app` một lần. |
| **Linux** (x86_64 hoặc aarch64, bản xem trước) | `Lotuspad-0.1.7-linux-x86_64.AppImage` hoặc `-linux-aarch64.AppImage` | `chmod +x Lotuspad-*.AppImage`, rồi chạy nó. Cần OpenGL và EGL, máy desktop nào cũng có. `./Lotuspad-*.AppImage agent …` chạy agent. |
| **Windows** x64 (bản xem trước) | `Lotuspad-<version>-windows-x64-setup.exe`, hoặc `-windows-x64.zip` để chạy từ thư mục bất kỳ | Bộ cài đặt là một wizard: cài vào Program Files (hoặc, chỉ cho riêng bạn, vào `%LOCALAPPDATA%\Programs`), có mục trong Start menu và trình gỡ cài đặt. Chưa có chữ ký, nên SmartScreen hỏi một lần: *More info › Run anyway*. Panel terminal còn chờ ConPTY. |

Lotuspad theo chế độ sáng hay tối của hệ thống. `--dark` hoặc `--light` để chọn khác.

Từ bản phát hành tới, Lotuspad được build từ `lotus-studio`, tức Lotuspad dựng lại theo từng tầng ([ADR 0144](docs/adr/0144-lotuspad-built-from-lotus-studio.vi.md)); tên file giữ nguyên, bản mới cài đè bản cũ, và `lotuspad [thư mục | file]` mở một thư mục hay một file. Bản hiện thực đầu tiên, `lotus-pad`, đã deprecated.

<details>
<summary><b>Build từ mã nguồn</b></summary>

Cần JDK 25 và Maven 3.9. Trên Linux, Skia cần thêm `libegl1`.

```bash
mvn -q -pl lotus-studio -am install -DskipTests
```

```bash
java --enable-native-access=ALL-UNNAMED -jar lotus-studio/target/quarkus-app/quarkus-run.jar .
```

Để tự đóng gói, chạy một trong các lệnh sau sau lần build đó:

```bash
lotus-studio/packaging/macos/build-app.sh arm64 target/dist   # hoặc x64; chỉ trên Mac cùng CPU
```

```bash
lotus-studio/packaging/linux/build-appimage.sh target/dist     # trên Linux; cần appimagetool
```

```bash
lotus-studio/packaging/windows/build-windows.sh target/dist    # trên Windows, trong Git Bash; cần Inno Setup 6
```

[Workflow phát hành](.github/workflows/release.yml) build cả sáu file cho mỗi tag `v*`, rồi ký và notarize app macOS ([Phát hành](CONTRIBUTING.vi.md#phát-hành)).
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
    a2ui["lotus.a2ui<br/>surface A2UI"]
    jwm["lotus.jwm<br/>cửa sổ, input, lớp GPU"]
    desktop["lotus.desktop<br/>cửa sổ, GPU, trình đọc màn hình"]
    process["lotus.process<br/>PTY và pipe"]
    git["lotus.git<br/>git dưới dạng giá trị"]
    agent["lotus.agent<br/>phiên, AgentScope, Codex, Claude Code"]
    pad["lotus.pad<br/>Lotuspad"]
    api --> motion
    core --> api
    kit --> api
    a2ui --> kit
    render --> core
    desktop --> render & jwm
    agent --> process
    pad --> desktop & kit & a2ui & agent & git & process
```

| Module | Là gì |
|---|---|
| `lotus.api` | Các giá trị công khai: `Node`, `Ui`, `Style`, `Cmd`, `Program`, `Image`, `Cells`, `Cursor`. |
| `lotus.motion` | Lò xo giải tích và quỹ đạo giữ nguyên vị trí và vận tốc khi đổi đích. |
| `lotus.core` | Flexbox, hit test, in cây, vòng lặp Model-Update-View, máy trạng thái `Interaction` (chuột, focus, phím, văn bản, cuộn, chuyển động), host không cửa sổ, cây trợ năng, và bộ đọc VT cho terminal. Chỉ phụ thuộc `java.base`. |
| `lotus.render` | Skia qua Skija: chữ, vẽ, cache hình ảnh, chụp PNG. |
| `lotus.kit` | Hệ thống thiết kế: token theme, thang chữ, component, icon Lucide, theme VS Code và TextMate. |
| `lotus.a2ui` | Surface A2UI v0.9 dưới dạng giá trị, vẽ bằng kit: bảng, biểu đồ, số liệu, ô nhập và nút mà agent đặt trong câu trả lời. Chỉ cần `lotus.kit`. |
| `lotus.jwm` | Bản JWM 0.4.25 của chúng tôi: cửa sổ, input, display link và các lớp GPU. Thư viện macOS được build từ mã nguồn ở mỗi lần build trên Mac. |
| `lotus.desktop` | Cửa sổ gốc trên `lotus.jwm`, Skia trên Metal, Direct3D 12 hoặc OpenGL, luồng render trên macOS, thanh menu macOS, và cầu nối trình đọc màn hình (VoiceOver, Narrator, Orca) qua AccessKit. |
| `lotus.process` | Tiến trình trên pseudo-terminal (FFM `posix_openpt` và `posix_spawn`) hoặc trên pipe. |
| `lotus.git` | Dòng lệnh git, đọc qua các định dạng cho máy: trạng thái, patch, vạch ở lề, blame. |
| `lotus.agent` | Mô hình phiên thuần và codec của nó; cầu nối tới AgentScope, Codex và Claude Code; một CLI và một server ACP. |
| `lotus.pad` | Lotuspad. |

Khoảng 135.000 dòng Java (3.700 dòng trong đó của JWM) và 90.000 dòng test, trong hơn 500 file test.

## Cách hoạt động

### Một khung hình

Một message không bao giờ đổi màn hình trực tiếp. Nó vào một hàng đợi, và vòng lặp áp dụng hàng đợi giữa hai khung
hình. `update` trả về trạng thái kế tiếp cùng các hiệu ứng dưới dạng dữ liệu. View chỉ được vẽ lại khi trạng thái là
một giá trị mới. Layout dùng lại mọi hộp có node là cùng một instance như ở khung trước. Hit test chạy trên cây đã đặt
chỗ trước khi vẽ, nên hover và hình con trỏ đúng ngay trong khung hiển thị chúng.

```mermaid
flowchart LR
    input["Input, hẹn giờ,<br/>Cmd đã xong"] --> queue["Hàng đợi message"]
    queue --> update["update(state, msg)<br/>→ Next(state, Cmd)"]
    update -- "Cmd: chạy ngay hoặc<br/>trên virtual thread" --> queue
    update --> same{"Cùng instance<br/>trạng thái?"}
    same -- có --> skip["Không vẽ gì"]
    same -- không --> view["view(state, ui)<br/>→ cây Node"]
    view --> binds["Binds.resolve<br/>(giữ phần không đổi)"]
    binds --> layout["Layout.measure<br/>(dùng lại Measured trước)"]
    layout --> placed["Interaction.placed<br/>(cuộn là một độ dời)"]
    placed --> hit["Hit test, con trỏ,<br/>cây trợ năng"]
    hit --> paint["Painter → Skia"]
```

### Phần chỉ vẽ lại khi nó đổi

Một phiên dài không được tốn hơn mỗi khung so với một phiên ngắn. Ba điều giữ chi phí phẳng:

- `ui.bind(value, render)` và `ui.split(items, key, …)` chỉ vẽ lại một phần khi lát model mà nó đọc thay đổi. Nếu
  không, chúng trả lại đúng instance node cũ (ADR 0078).
- Layout nhận lại kích thước và vị trí của mọi node nó đã đo (ADR 0059).
- Một cột windowed đo mọi con có khóa nhưng chỉ đặt chỗ những con gần vùng nhìn. Cuộn qua chúng thì layout lại cây
  mà không chạy view (ADR 0061).

```mermaid
flowchart TB
    state["Trạng thái mới"] --> bind{"Thứ bind này đọc<br/>có đổi không?"}
    bind -- không --> reuse["Cùng instance Node"]
    bind -- có --> render["render(value)<br/>→ Node mới"]
    reuse --> measured{"Cùng instance<br/>với khung trước?"}
    render --> measured
    measured -- có --> keep["Giữ hộp đã đo"]
    measured -- không --> measure["Đo hộp này"]
    keep --> window["Cột windowed:<br/>chỉ đặt chỗ các hàng gần vùng nhìn"]
    measure --> window
```

### Vẽ trên macOS

Luồng UI ghi mỗi khung thành một `Picture` của Skia và không bao giờ chờ GPU. Một luồng render phát lại picture mới
nhất vào một drawable Metal và đưa lên màn hình. Nếu hai picture đến trước khi nó rảnh, picture cũ bị bỏ. Khi người
dùng đang kéo đổi cỡ cửa sổ, khung được vẽ trên luồng UI, trong transaction của chính cửa sổ, nên nội dung bám theo
mép cửa sổ (ADR 0070).

```mermaid
sequenceDiagram
    participant UI as Luồng UI
    participant P as Presenter (một chỗ, mới nhất thắng)
    participant R as Luồng lotus-render
    participant GPU as Metal
    UI->>UI: update, view, layout
    UI->>P: ghi khung thành Picture
    Note over UI: xử lý ngay input kế tiếp
    P-->>R: picture mới nhất
    R->>GPU: phát lại vào drawable
    GPU-->>R: hiển thị ở lần làm tươi kế
    Note over UI,GPU: khi đang kéo đổi cỡ, luồng UI tự vẽ (MetalLayer)
```

### Agent và phiên

Mọi backend nói qua một port và chuyển những gì nó nghe thành `AgentEvent`. Một reducer thuần gộp các event thành
`Session`, và view vẽ nó. Phiên được ghi xuống đĩa thành các khối nối thêm: cả phiên một lần mỗi lần chạy, rồi chỉ phần
đã đổi ở mỗi lần lưu. Phiên còn giữ id mà backend dùng cho cuộc trò chuyện, nên sau khi khởi động lại nó tiếp tục
chính cuộc trò chuyện của backend thay vì kể lại cuộc trò chuyện (ADR 0068).

```mermaid
flowchart LR
    composer["Ô soạn"] --> port["AgentPort"]
    port --> scope["AgentScope HarnessAgent<br/>Anthropic API,<br/>dịch vụ tương thích OpenAI"]
    port --> codex["Codex app-server<br/>(JSON-RPC)"]
    port --> claude["Claude Code<br/>(stream-json, control request)"]
    scope & codex & claude --> events["Dòng AgentEvent"]
    events --> session["Session<br/>(reducer thuần)"]
    session --> view["Hội thoại, phê duyệt,<br/>diff, review"]
    session --> codec["SessionCodec.append"]
    codec --> disk[("Phiên trong ~/.lotuspad<br/>một khối mỗi lần lưu")]
    crew["CrewServer<br/>(MCP loopback)"] -. "spawn_session,<br/>message_session" .-> port
```

### Terminal

Shell chạy trên một pseudo-terminal thật, mở qua Foreign Function API của Java, không có mã native nào của riêng
chúng tôi. Output được đọc ngoài luồng UI thành một màn hình bất biến, và view hiện nó thành lưới ô. Bộ đệm giữa hai
bên có giới hạn, nên một lệnh in mãi không làm đầy bộ nhớ (ADR 0019).

```mermaid
flowchart LR
    shell["Shell hoặc task"] <--> pty["PtyProcesses<br/>posix_openpt, posix_spawn (FFM)"]
    pty -- byte --> feed["TermFeed<br/>bộ đệm có giới hạn, luồng đọc"]
    feed --> vt["VtParser → Screen<br/>(thuần)"]
    vt --> cells["Cells"] --> grid["Node.Grid"] --> paint["Painter"]
    keys["Phím"] --> termkeys["TermKeys"] --> pty
```

### Trình đọc màn hình

Vai trò, tên và trạng thái là dữ liệu trên các hộp. Mỗi khung đã đặt chỗ cho ra một cây trợ năng thuần, được dùng lại
theo identity như layout. Một cầu nối chuyển nó thành cập nhật AccessKit cho VoiceOver, Narrator hoặc Orca, và không
dựng gì cho tới khi có trình đọc lắng nghe. Điều trình đọc yêu cầu quay về thành một sự kiện `Interaction.Read`, gửi
đúng message mà một cú nhấn hay một phím sẽ gửi (ADR 0073).

```mermaid
flowchart LR
    placed["Khung đã đặt chỗ"] --> tree["AccessTree<br/>(thuần, dùng lại theo identity)"]
    tree --> update["AccessUpdate"] --> kit["AccessKit (FFM)"]
    kit --> mac["macOS<br/>VoiceOver"]
    kit --> win["Windows<br/>UI Automation"]
    kit --> linux["Linux<br/>AT-SPI"]
    mac & win & linux -. "hành động của trình đọc" .-> read["Interaction.Read"]
    read --> msg["Message mà cú nhấn<br/>hay phím gửi"]
```

### Giao diện do agent vẽ

Agent có thể trả lời bằng một khối ` ```a2ui ` (A2UI v0.9). `lotus.a2ui` gộp các message của nó thành một `Surface`
và vẽ bằng component của kit: bảng, biểu đồ, số liệu, ô nhập và nút, ngay khi khối còn đang được viết. Hành động của
một nút trở thành yêu cầu kế tiếp gửi agent (ADR 0075).

```mermaid
flowchart LR
    reply["Câu trả lời của agent<br/>có khối a2ui"] --> fold["Surface<br/>(gộp message, dữ liệu theo JSON pointer)"]
    fold --> view["SurfaceView<br/>(lotus.kit)"]
    view --> user["Người dùng điền ô nhập,<br/>nhấn nút"]
    user --> signal["Signal"] --> request["GenUi.request"]
    request --> next["Yêu cầu kế tiếp<br/>gửi agent"]
    next -.-> reply
```

## Tình trạng

Lotus và Lotuspad còn non trẻ (0.1.7), và API vẫn sẽ thay đổi. Lotuspad được làm trên macOS trước. Bản
Linux chạy được (đã kiểm tra trong cửa sổ X thật); Linux và Windows đều là bản xem trước.

Tiếp theo: ConPTY cho terminal trên Windows, bản build có chữ ký, và việc vẽ không bao
giờ chờ chương trình (ADR 0072). Ghi chép nghiên cứu cho từng phần nằm ở [`docs/research`](docs/research).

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
