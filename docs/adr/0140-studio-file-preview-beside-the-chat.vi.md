# 140. Studio hiện các tệp của một phiên bên cạnh cuộc trò chuyện

> Bản tiếng Anh: [0140-studio-file-preview-beside-the-chat.md](0140-studio-file-preview-beside-the-chat.md). Giữ hai bản đồng bộ trong cùng một commit.

- **Ngày:** 2026-12-14
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Trong view Agent của Lotus Studio, nhấn vào một tệp mà agent đã sửa sẽ mở nó trong
  editor, rời khỏi cuộc trò chuyện. Lotuspad hiện tệp đó trong panel bên phải của view Agent, thành
  một tab sau Overview và Timeline, và có lệnh palette Close File Preview để đóng nó. Bản xem trước
  của Lotuspad cũng vẽ quá nhiều mỗi khung hình, nên một phiên dài bị giật.

## Quyết định

**Trạng thái là một giá trị cho mỗi phiên.** `domain.agent.FilePreview` giữ các tệp đang mở thành
tab (tối đa 8; mở thêm thì đóng tab được hiện lâu nhất), tab nào đang hiện, và những gì đã đọc được
của mỗi tệp (đang đọc, đã đọc, không còn, lỗi). `FilePreviews` giữ một cái cho mỗi id phiên trong
`Agent.previews`; đóng một phiên thì quên luôn cái của nó. Luật (`FilePreviewLawsTest`): mở một tệp
đang mở thì hiện nó và không thêm tab; dải tab giữ thứ tự; đóng tab đang hiện thì hiện tab trước nó,
hoặc tab sau nó nếu là tab đầu; đóng tab cuối cùng thì hiện Overview; tệp của một phiên không bao giờ
làm đổi tệp của phiên khác.

**Cái gì mở nó.** Chip của một tệp đã đổi dưới một lượt đã xong mở diff của nó; nút Open file mới của
một lệnh gọi công cụ trên một tệp mở nội dung của nó. Cả hai gửi `FilePreviewMessage.Open`; ngoài
view Agent, `FilePreviewHandler` mở tệp trong editor thay vào đó, như chip từng làm. Mở thì mở panel
bên phải. Công tắc File và Diff của tab hiện khi phiên đã đổi tệp; Open in Editor (và nhấn đúp vào
tab) hiện view Editor trên tệp đó.

**Việc đọc là request, ngoài luồng UI.** `ReadPreview` đọc tệp như editor đọc và, khi phiên đã đổi
nó, so diff với văn bản phiên bắt đầu, nên các dấu ở gutter được tính tại nơi đọc
(`infrastructure.agent.PreviewReader`). Tệp không có trên đĩa là `FilePreview.Missing`, một trạng
thái riêng chứ không phải lỗi: chế độ File ghi "Deleted by the session" khi thay đổi của phiên đã xoá
nó (nội dung của nó nằm trong Diff), nếu không thì ghi rằng nó không còn trên đĩa. Nó được hỏi một lần mỗi lần mở, và lại được reaction
`PreviewsFollowAgent` hỏi khi agent sửa tệp đó hoặc kết thúc một lượt.

**Vẽ một lần, dùng lại khi không có gì đổi.** Panel đang hiện một tệp được memo trong
`FilePreviewView` theo bản xem trước, các thay đổi của phiên, look và settings, mỗi thứ so theo định
danh, nên một từ được stream tới trả lại đúng node cũ và không phần nào của panel được layout hay vẽ
lại. Cả tệp lẫn diff của nó đều là editor chỉ đọc, chỉ vẽ những dòng đang thấy; diff là một văn bản
với các dòng `@@` và, trước mỗi dòng, số dòng của nó trong văn bản cũ và mới cùng dấu, các số được
làm mờ bằng `Paints`, các dòng thêm và bớt nằm trên màu nền. Văn bản đó là `domain.agent.PreviewDiff`,
dựng một lần từ thay đổi và giữ theo định danh của thay đổi (`FilePreviewView.DIFFS`, 16 mục), nên
đổi look hay settings không diff lại; các con số đếm cũng lấy từ nó, một lần diff thay cho hai. Khi không mở bản xem trước nào thì
không tốn gì: panel vẽ Overview như trước.

**Lệnh.** `agent.close-preview`, Close File Preview, đóng tệp đang hiện và chỉ được đưa ra khi view
Agent đang hiện một tệp; khi đó Close Tab (⌘W) cũng đóng nó, nếu không thì đóng tab của editor. Các
tab Overview và Timeline hiện trang của chúng và giữ các tệp vẫn mở.

## Hệ quả

- Số dòng của diff là một phần văn bản của nó, không phải một cột mỗi dòng một hàng (cách đó làm một
  thay đổi 5000 dòng tốn khoảng 2 ms và 1,4 MB mỗi khung hình): editor chỉ đọc chỉ vẽ những dòng đang
  thấy, kể cả số. Chọn và sao chép từ diff lấy cả số cùng code.
- `StudioBench.streamedWordsBesideAFile` (`-Dbench=true`) đo một từ được stream khi đang hiện một tệp
  5000 dòng, dạng văn bản và dạng diff, so với Overview; khi đã ấm máy, chúng tốn như nhau.
  Có số dòng, một từ được stream cạnh một diff 5000 dòng vẫn cấp phát như cũ (4,0 MB mỗi bước ở 100
  lượt, 3,7 MB ở 400) và không dựng panel nào.
- Kiểm thử: `FilePreviewLawsTest`, `FilePreviewHandlerTest`, `PreviewReaderTest` (tệp không còn là
  `Missing`), `PreviewDiffLawsTest` (số của mỗi dòng là số cũ và mới của nó, căn phải; các đoạn phủ
  mỗi dòng đúng một lần; các con số đếm là của thay đổi), `StudioFilePreviewTest` (chip mở diff có số
  dòng, tab hiện tệp đọc từ đĩa, tệp đã xoá hiện là đã xoá, một từ được stream không dựng lại panel,
  Close File Preview và Close Tab đóng nó, mỗi phiên giữ tệp của riêng nó).
