# 75. Generative UI trong hội thoại

> Bản tiếng Anh: [0075-generative-ui.md](0075-generative-ui.md). Giữ hai bản đồng nhất trong cùng một commit.

- **Ngày:** 2026-12-06
- **Trạng thái:** Đã chấp nhận

## Bối cảnh

Câu trả lời là Markdown. Có những câu trả lời dễ đọc hơn khi là một giao diện: bảng để so sánh, biểu đồ, form mà agent
cần giá trị, một lựa chọn, vài con số đặt cạnh nhau. A2UI mô tả giao diện như vậy bằng JSON: một danh sách phẳng các
component theo id, một data model mà chúng đọc và ghi theo path, và các action gửi về agent. Lotus vẽ bằng Skia, không
có trình duyệt, nên không thể hiện HTML hay iframe trong chat. Cả ba backend (agent của Lotuspad, Claude Code, Codex)
đều viết text, và chỉ backend đầu có tool do Lotuspad định nghĩa.

## Quyết định

- **Module mới `lotus.a2ui` (`lotus-a2ui`)**, thuần, chỉ cần `lotus.kit`:
  - `Surface.read` gộp các thông điệp A2UI v0.9 (`createSurface`, `updateComponents`, `updateDataModel`,
    `deleteSurface`) thành một `Surface`: dạng mảng JSON, JSONL hoặc một thông điệp, có hay không có `"version"`, hoặc
    một object trần `{"surfaceId","components","data"}` như tham số của một lệnh render. Surface cần component `root`.
    Cái gì không đọc được thì thành lỗi nói rõ lý do, không bao giờ là exception.
  - `Data` đọc và ghi model theo JSON pointer.
  - `SurfaceView.view(surface, kit, on)` vẽ bằng component của kit: catalog cơ bản (`Text` h1–h5, caption và body,
    `Row`, `Column`, `List`, `Card`, `Divider`, `Tabs`, `Modal` vẽ tại chỗ, `Button`, `TextField`, `CheckBox` dạng
    công tắc, `ChoicePicker` dạng segment, `Slider` dạng thanh với − và + theo bước tròn, `DateTimeInput` dạng ô nhập;
    `Image`, `Icon`, `Video`, `AudioPlayer` thành một dòng ghi tên) và một catalog của lotus: `Table` (title, columns,
    rows, source, đúng dạng catalog bảng của OpenIntelligentUI), `Chart` (cột, đường, tròn, vẽ thành một `Drawing`
    bằng màu series của bảng màu terminal, `Charts`) và `Stat`. Prop là literal hoặc `{"path"}`; children là id hoặc
    template lặp theo danh sách. Component lạ, thiếu, vòng lặp, sâu quá 32 tầng hoặc quá 1.000 component thành một dòng
    chữ mờ.
  - Thao tác của người dùng là một `Signal`: `Changed(path, value)`, `Acted(name, context)` với context đọc từ model
    lúc bấm, `Opened(url)` cho `functionCall openUrl`. `Acted.message` là thông điệp client v0.9.
  - `Json` là bản sao của `lotus.agent.Json` với các hàm đọc để public; module này không được phụ thuộc `lotus-agent`.
- **Trong hội thoại, một block.** Block có ngôn ngữ `a2ui` trong câu trả lời được vẽ thành surface của nó
  (`GenUi.block`, gọi từ `HarnessView.reply`); block không đọc được, như khi đang viết dở, hiện dạng code kèm một dòng
  nói lý do. Cách này giống nhau trên mọi backend và không đổi format session: block chính là text của câu trả lời.
- **Giá trị người dùng nhập giữ theo từng block.** `Chat.forms` giữ một model cho mỗi block, khóa theo session, item và
  vị trí của block (`GenUi.prefix`). `Harness.UiSignal` với `Changed` ghi vào đó. Câu trả lời được memo theo text và
  chỉ các form của chính nó, nên một phím gõ chỉ dựng lại một câu trả lời. Form chỉ ở trong bộ nhớ: mở lại app thì hiện
  lại giá trị của agent.
- **Một action là request tiếp theo.** `Acted` gửi `GenUi.request`: một dòng nêu tên action và thông điệp client v0.9
  dạng JSON. Nó đi qua `Harness.submit`, nên session đang bận thì thành steer. Bản nháp trong composer được giữ nguyên.
  `Opened` mở link như link trong chat.
- **Agent được dặn ngắn gọn.** `lotus.agent.UiBlocks.INSTRUCTIONS` (khoảng 450 token) nêu block, dạng và catalog. Nó đi
  cuối prompt của agent Lotuspad, thành `--append-system-prompt` của Claude Code, và thành developer instructions của
  Codex (`-c developer_instructions` cho `codex exec`, `developerInstructions` trong `thread/start` của app-server).
  Cache của provider giữ chi phí của nó ở request đầu.

Luật: `DataLawsTest` (path đọc lại cái đã ghi, lần ghi sau thắng, ghi lại cái đang có không đổi gì), `SurfaceLawsTest`
(mỗi component một thông điệp đọc giống một thông điệp gồm tất cả; component cuối cùng của một id thắng),
`ChartsLawsTest` (trục chứa mọi giá trị và số 0; giá trị nào cũng vẽ được), `JsonLawsTest`; `SurfaceViewTest` và
`GenUiTest` vẽ catalog, input ghi đúng path và action mang context của nó.

## Hệ quả

- Không có HTML, script hay 3D trong chat. Trình duyệt trong sidebar (`lotus-browser`) để sau.
- `Image` chưa tải ảnh, và `Icon` hiện tên của nó.
- Form không được lưu cùng session.
- `functionCall` ngoài `openUrl` và giá trị `{"call"}` không được chạy; giá trị như vậy coi như thiếu.
