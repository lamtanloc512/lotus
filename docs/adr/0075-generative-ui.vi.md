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
  - `Surface.read` gộp các thông điệp A2UI v0.9 (`createSurface` với `primaryColor` của theme và `sendDataModel`,
    `updateComponents`, `updateDataModel` (không có `value` thì xoá path đó), `deleteSurface`) thành một `Surface`:
    dạng mảng JSON, JSONL hoặc một thông điệp, có hay không có `"version"`, hoặc một object trần
    `{"surfaceId","components","data"}`. `Surface.read(text, before)` nối tiếp các surface mà text trước đã tạo
    (`Surface.all`). `Surface.partial` đọc một text bị cắt dở được tới đâu hay tới đó (`Json.partial`: cắt sau object
    hoặc mảng cuối cùng đã đóng, rồi đóng phần còn mở). Surface cần component `root`. Cái gì không đọc được thì thành
    lỗi nói rõ lý do, không bao giờ là exception.
  - `Data` đọc, ghi và xoá model theo JSON pointer.
  - `Functions` chạy các hàm mà prop có thể gọi: `formatString` (chỗ `${/path}`), `formatNumber`, `formatCurrency`,
    `formatDate`, `pluralize`, `required`, `regex`, `length`, `numeric`, `email`, `and`, `or`, `not`. Hàm lạ coi như
    thiếu.
  - `SurfaceView.view(surface, kit, on, assets)` vẽ bằng component của kit: catalog cơ bản (`Text` h1–h5, caption và
    body; `Row`, `Column` với `justify`, `align` và `weight`; `List`; `Card`; `Divider`; `Tabs`; `Modal`, nút kích hoạt
    mở nội dung trong một card ngay bên dưới, có nút đóng; `Button`; `TextField` ngắn, dài (editor nhiều dòng), số và
    obscured (hiện dấu chấm; gõ thì thêm vào cuối, xoá thì bớt từ cuối); `CheckBox` dạng công tắc; `ChoicePicker`
    mặc định theo `displayStyle` của spec là `checkbox`, mỗi lựa chọn một dòng (nút radio cho `mutuallyExclusive`, biến
    thể mặc định, ô chọn cho `multipleSelection`, bấm cả dòng), hoặc dạng chip khi `displayStyle: "chips"`, có
    `filterable`; `Slider` kéo trên thanh hoặc bấm − và +; `DateTimeInput` là ô nhập theo
    dạng mà `enableDate` và `enableTime` yêu cầu, giữ trong `min` và `max`; `Image` với ảnh mà host cung cấp cho địa
    chỉ của nó (`Assets.images`), cỡ theo variant; `Icon` lấy từ icon của kit; `Video` và `AudioPlayer` là một link
    mở chúng) và một catalog của lotus: `Table`, `Chart` (cột, đường, tròn, một `Drawing` bằng màu series của bảng màu
    terminal, `Charts`) và `Stat`. `primaryColor` của theme thành màu primary của kit (`Theme.withPrimary`).
  - Kiểm tra: `checks` của input (`{"condition", "message"}` hoặc một lời gọi hàm kèm `message`) và
    `validationRegexp` hiện lỗi dưới input khi nó đã có giá trị hoặc khi đã có người bấm thử một nút. Bấm nút khi còn
    kiểm tra nào trên surface thất bại thì không gửi gì, chỉ đánh dấu surface là đã bấm thử để mọi lỗi hiện ra.
  - Những gì view tự giữ (tab đang hiện, modal đang mở, bộ lọc, nút đã bấm thử) nằm dưới `/_ui` trong model
    (`SurfaceView.OWN`) và không bao giờ được gửi theo action.
  - Thao tác của người dùng là một `Signal`: `Changed(path, value)`, `Acted(name, context, model)` với context đọc lúc
    bấm và cả model khi surface yêu cầu, `Opened(url)`. `Acted.message` là thông điệp client v0.9, model nằm trong
    `metadata.a2uiClientDataModel`.
  - Component lạ, thiếu, vòng lặp, sâu quá 32 tầng hoặc quá 1.000 component thành một dòng chữ mờ; khi block còn đang
    được viết thì component thiếu bị bỏ qua.
  - `Json` là bản sao của `lotus.agent.Json` với các hàm đọc để public, vì module này không được phụ thuộc
    `lotus-agent`.
- **Trong hội thoại, một block.** Block có ngôn ngữ `a2ui` trong câu trả lời được vẽ thành surface của nó
  (`GenUi.block`, gọi từ `HarnessView.reply`). Nó nối tiếp các surface mà các câu trả lời trước trong session đã tạo
  (`GenUi.before`, tính một lần cho mỗi item), nên agent có thể đáp một action bằng cách cập nhật chính surface đó.
  Block đang viết dở hoặc bị cắt được vẽ tới đâu hay tới đó, kèm một dòng nói vậy; block không đọc được gì hiện dạng
  code kèm một dòng nói lý do. Cách này giống nhau trên mọi backend và không đổi format session: block chính là text
  của câu trả lời.
- **Giá trị người dùng nhập giữ theo từng block, qua cả lần mở lại app.** `Chat.forms` giữ một model cho mỗi block,
  khóa theo session, item và vị trí của block (`GenUi.prefix`). `Harness.UiSignal` với `Changed` ghi vào đó và lưu mọi
  form vào `~/.lotuspad/forms.json` (`AgentPort.saveForms`, 200 form đổi gần nhất); lần mở sau đọc lại
  (`FormsKept`). Một phần hội thoại được memo chỉ theo form của chính các item của nó (`GenUi.within`), nên một phím gõ
  chỉ dựng lại một phần. LongBench `frames` trước và sau, 500 và 2.000 item: thời gian như nhau trong mức nhiễu, view
  cấp phát thêm khoảng 1–2%.
- **Ảnh.** Path tương đối hoặc địa chỉ `file:` được đọc từ thư mục của session như chat đọc ảnh. Địa chỉ `http(s)` được
  tải khi một lượt kết thúc (`Harness.pictures`, `GenUi.fetch`: tối đa 16 ảnh mỗi lượt, mỗi ảnh 8 MB) và giữ trong
  `Chat.pictures`.
- **Một action là request tiếp theo.** `Acted` gửi `GenUi.request`: một dòng nêu tên action và thông điệp client v0.9
  dạng JSON. Nó đi qua `Harness.submit`, nên session đang bận thì thành steer. Bản nháp trong composer được giữ nguyên.
  `Opened` mở link như link trong chat.
- **Agent được dặn ngắn gọn, và có thể tắt.** `lotus.agent.UiBlocks.INSTRUCTIONS` (khoảng 450 token) nêu block, dạng và
  catalog. Nó đi cuối prompt của agent Lotuspad (`AgentOptions.generativeUi`), thành `--append-system-prompt` của
  Claude Code, và thành developer instructions của Codex (`-c developer_instructions` cho `codex exec`,
  `developerInstructions` trong `thread/start` và `thread/resume` của app-server; đã đối chiếu với schema của
  codex-cli 0.173.0). Setting **Agent › Conversation › Generative UI** (`agent.generative_ui`, mặc định bật) tắt nó;
  các backend dòng lệnh đọc setting khi khởi động một process (`UiBlocks.on`). Context của mọi backend liệt kê nó thành
  một dòng riêng (`UiBlocks.part`).

Luật: `DataLawsTest` (path đọc lại cái đã ghi, lần ghi sau thắng, ghi lại cái đang có không đổi gì, xoá cái đã ghi thì
không còn gì), `SurfaceLawsTest` (mỗi component một thông điệp đọc giống một thông điệp gồm tất cả; component cuối cùng
của một id thắng; nối tiếp một surface giống đọc hai text làm một; đọc partial một text trọn vẹn giống đọc text đó, và
text bị cắt chỉ có những component mà bản trọn vẹn có), `FunctionsLawsTest` (`not` hai lần là giá trị ban đầu, `and` và
`or` của một giá trị là chính nó, `required` đúng khi và chỉ khi text không trống, template không có chỗ thay là chính
nó), `ChartsLawsTest`, `JsonLawsTest`; `SurfaceViewTest` và `GenUiTest` vẽ catalog, input ghi đúng path, action mang
context, kiểm tra thất bại giữ nút lại, modal mở ra.

## Hệ quả

- Không có HTML, script hay 3D trong chat. Trình duyệt trong sidebar (`lotus-browser`) để sau.
- Modal mở trong dòng hội thoại, ngay dưới nút kích hoạt, không đè lên cửa sổ.
- Ô obscured chỉ sửa được ở cuối.
- Ngày tháng không có lịch để chọn; phải gõ.
- Ảnh từ web hiện khi lượt viết ra nó kết thúc.
