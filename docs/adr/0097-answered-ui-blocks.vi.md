# 97. Khối UI đã được trả lời

> Bản tiếng Anh: [0097-answered-ui-blocks.md](0097-answered-ui-blocks.md). Sửa bản này thì sửa cả bản kia trong cùng commit.

- **Ngày:** 2026-12-08
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Một khối UI trong câu trả lời ([0075](0075-generative-ui.vi.md)) gửi action của nút làm yêu cầu kế tiếp của người dùng. Sau đó surface vẫn nguyên như cũ: các ô nhập vẫn nhận gõ và focus, nút vẫn bấm lại được. Người dùng không biết lần bấm đã có tác dụng và có thể gửi cùng một câu trả lời hai lần.

## Quyết định

Khối đã được trả lời thì vẽ ở dạng chỉ đọc. Khối nào đã được trả lời được suy ra chỉ từ transcript, nên khởi động lại vẫn thấy y như vậy và không lưu thêm state nào.

- **Một khối vẽ gì.** Mỗi khối vẽ một surface: surface cuối cùng mà các message của khối nhắc tới (`Surface.named`, chính là id mà `Surface.read` trả về khi khối đọc được).
- **Khi nào được trả lời.** Một yêu cầu action là yêu cầu do `GenUi.request` viết; `GenUi.acted` đọc lại tên action và id surface từ client message A2UI nằm trong đó. Một khối là `Sent` khi có một message của người dùng ở sau nó (yêu cầu hoặc steer) là action trên surface của nó. Nếu không, khối là `Stale` khi có một khối sau vẽ cùng surface. Còn lại là `Live`. Vậy chỉ khối mới nhất chưa được trả lời của một surface nhận input (`Answers`). Khóa là id surface chứ không phải khóa của khối, vì một khối sau tiếp tục surface đó (`Shows.before` của [0075](0075-generative-ui.vi.md)) là một khối mới trên cùng surface.
- **Trông ra sao.** `SurfaceView.Assets.locked(pressed)`: mỗi ô nhập hiện giá trị nó đang giữ (tức giá trị đã gửi, vì sau đó không gì đổi được nó) dưới dạng chữ thường trong khung của ô trên nền muted, nên không nhận focus. Lựa chọn, công tắc và slider giữ nguyên dáng nhưng không có handler, và hover giữ màu lúc nghỉ. Các lựa chọn không được chọn bị làm mờ. Nút không gửi gì, và mọi nút trừ nút có action đã trả lời đều bị làm mờ, nên câu trả lời nổi bật. Tab, modal và link vẫn mở được, vì chúng không đổi gì mà action gửi đi. `GenUi` đặt một dòng nhẹ dưới surface: dấu check và "Sent", hoặc "Shown again further down" với khối stale. `lotus.a2ui` vẫn chỉ cần `lotus.kit`.
- **Chi phí.** `Answers.of(Session)` giữ, cho mỗi session, kết quả fold mọi item trừ item cuối. Mỗi frame chỉ fold các item thêm từ lần trước cộng với item cuối (câu trả lời có thể đang stream), và gọi lại trên cùng danh sách item thì trả về kết quả đã giữ. Lock của một part là một lần tìm nhị phân trên các khối của session. Chúng nằm trong khóa memo của part và của câu trả lời, nên một part được vẽ lại khi một khối của nó vừa được trả lời, và chỉ khi đó. Số đo `LongBench frames` ở `docs/research/stability.vi.md`.

Các luật trong `AnswersLawsTest`: một khối là `Sent` đúng khi có action sau nó nhắc surface của nó, với tên của action cuối cùng như vậy; action trên surface khác không đổi lock nào; thêm item không bao giờ mở khóa một khối, và khối `Sent` vẫn `Sent`; chỉ khối mới nhất chưa được trả lời của một surface là `Live`; fold được giữ bằng fold khi thêm item và item cuối dài ra; `GenUi.acted` trả lại tên và surface của action đã tạo ra yêu cầu. Trong `SurfaceLawsTest`, văn bản đọc được thì nhắc tới đúng surface nó đọc thành. Headless trong `LockedSurfaceTest` (`lotus.a2ui`: sau khi bấm, chọn, bật tắt, gõ và bấm lại không đổi gì, không gì nhận focus, view bị khóa không có handler, và chỉ nút đã bấm cùng các lựa chọn đã chọn không bị làm mờ) và `HarnessTest.aSurfaceWhoseActionWasSentTakesNoMoreInput` (Lotuspad với agent theo kịch bản: form hiện với "Sent" và không gửi thêm gì). Ảnh từ `AnswerShots`.
