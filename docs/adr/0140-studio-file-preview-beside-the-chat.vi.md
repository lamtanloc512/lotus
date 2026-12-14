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
của mỗi tệp (đang đọc, đã đọc, lỗi). `FilePreviews` giữ một cái cho mỗi id phiên trong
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
(`infrastructure.agent.PreviewReader`). Nó được hỏi một lần mỗi lần mở, và lại được reaction
`PreviewsFollowAgent` hỏi khi agent sửa tệp đó hoặc kết thúc một lượt.

**Vẽ một lần, dùng lại khi không có gì đổi.** Panel đang hiện một tệp được memo trong
`FilePreviewView` theo bản xem trước, các thay đổi của phiên, look và settings, mỗi thứ so theo định
danh, nên một từ được stream tới trả lại đúng node cũ và không phần nào của panel được layout hay vẽ
lại. Cả tệp lẫn diff của nó đều là editor chỉ đọc, chỉ vẽ những dòng đang thấy; diff là một văn bản
với các dòng `@@` và dấu, các dòng thêm và bớt nằm trên màu nền. Khi không mở bản xem trước nào thì
không tốn gì: panel vẽ Overview như trước.

**Lệnh.** `agent.close-preview`, Close File Preview, đóng tệp đang hiện và chỉ được đưa ra khi view
Agent đang hiện một tệp; khi đó Close Tab (⌘W) cũng đóng nó, nếu không thì đóng tab của editor. Các
tab Overview và Timeline hiện trang của chúng và giữ các tệp vẫn mở.

## Hệ quả

- Diff bên cạnh cuộc trò chuyện không có số dòng cũ và mới, khác với các hàng của hộp thoại xung đột:
  một cột mỗi dòng một hàng làm một thay đổi 5000 dòng tốn khoảng 2 ms và 1,4 MB mỗi khung hình.
- `StudioBench.streamedWordsBesideAFile` (`-Dbench=true`) đo một từ được stream khi đang hiện một tệp
  5000 dòng, dạng văn bản và dạng diff, so với Overview; khi đã ấm máy, chúng tốn như nhau.
- Kiểm thử: `FilePreviewLawsTest`, `FilePreviewHandlerTest`, `PreviewReaderTest`,
  `StudioFilePreviewTest` (chip mở diff, tab hiện tệp đọc từ đĩa, một từ được stream không dựng lại
  panel, Close File Preview và Close Tab đóng nó, mỗi phiên giữ tệp của riêng nó).
