# 88. Gợi ý hoàn thành (completion)

> Bản đọc tiếng Việt của [0088-completions.md](0088-completions.md). Sửa bản này thì sửa bản kia trong cùng commit.

- **Ngày:** 2026-12-07
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Danh sách gợi ý chỉ hiện nhãn của server, một dòng chi tiết, và chèn một đoạn chữ phẳng. Những gì
  giao thức cho thêm đều bị bỏ: các sửa đổi đi kèm một mục (một dòng import ở đầu file), chi tiết và tài liệu mà server
  chỉ điền khi được hỏi (`completionItem/resolve`), các điểm dừng Tab của snippet và lệnh của mục. Đo với các server
  thật ngày 2026-12-07: mục của TypeScript, Python và C đến mà không có chi tiết, và một class Java chọn từ danh sách
  không bao giờ được import.

## Quyết định

- **Các sửa đổi đi kèm một mục.** `Lsp.Completion.also` giữ `additionalTextEdits` của mục, theo vị trí trong đoạn chữ
  lúc server được hỏi. `Lsp.accept` thay chữ đang gõ và làm các sửa đổi đó trong một lượt (`Lsp.apply`); sửa đổi nào
  chồng lên chữ đang gõ thì bị bỏ, và con trỏ đứng ngay sau chữ vừa chèn, dịch theo phần mà các sửa đổi phía trước đã
  thêm hoặc bớt. Luật trong `LspLawsTest` (`acceptingIsTheWordAndItsEditsInOneBatch`, `anEditOverTheWordIsLeftOut`).
- **Hỏi thêm về một mục (resolve).** Lotuspad khai báo `completionItem.resolveSupport` (documentation, detail,
  `additionalTextEdits`), tài liệu dạng Markdown và label details. Khi server có `resolveProvider`, mỗi mục được liệt
  kê có một `ref` (`Lsp.Completion.ref`), và `LspClients` chỉ giữ các mục của danh sách cuối cùng theo ref đó, nên một
  mục được gửi lại nguyên vẹn (cả `data`) và không có gì dồn lại; mục của danh sách cũ hơn thì không hỏi.
  `LanguagePort.resolve(file, completion)` hỏi server (`LspPolicy.Kind.RESOLVE`, thụ động: câu hỏi mới hơn thay câu
  cũ) và `Lsp.resolved(listed, answer)` giữ phần chèn gì và chèn ở đâu từ danh sách (danh sách đã được lọc theo nó),
  lấy tài liệu từ câu trả lời, lấy chi tiết của câu trả lời khi có (cả chữ ký hoặc kiểu, đầy đủ hơn của danh sách)
  và các sửa đổi khi danh sách không có, rồi đặt `ref` về 0. Luật trong `LspLawsTest` (`resolvingSettlesAndKeepsWhatGoesIn`); qua một process thật trong
  `LspCompletionTest` (`ScriptedServer` liệt kê và trả lời resolve).
- **Giải thích mục đang chọn.** Khi danh sách mở, khi lựa chọn di chuyển hoặc khi gõ làm thay đổi những gì hiện ra,
  dòng đang chọn được hỏi resolve nếu được (`Code.resolveChosen`, câu trả lời `Code.Resolved` cho danh sách và ref đó;
  câu trả lời lỗi thì giữ mục như cũ và không hỏi lại). Mục đang chọn có tài liệu thì hiện một thẻ bên cạnh danh sách
  (`Code.DOC_WIDTH`, cuộn khi cao quá `Code.DOC_HEIGHT`): chi tiết bằng font của code, rồi tài liệu đọc như Markdown,
  giống thẻ hover. Test trong `CodeTest` (`theChosenCompletionIsResolvedAndItsDocumentationShownBesideTheList`); ảnh từ
  `CompletionShots`.
- **Chọn trước khi kịp resolve.** Một mục được chọn khi vẫn còn resolve được và chưa có sửa đổi đi kèm (jdtls chỉ đưa
  import của một class khi được hỏi) thì được gõ ngay rồi resolve sau (`Code.Imports`): các sửa đổi kết thúc trước hoặc
  đúng chỗ chữ bắt đầu được thực hiện (`Lsp.late`), nếu đoạn chữ tới đó chưa đổi từ lúc chọn; con trỏ đứng sau chữ nếu
  từ lúc đó chưa gõ gì, ngược lại ở chỗ đang gõ, dịch theo các sửa đổi đó. Chữ và import là hai bước undo. Luật trong
  `LspLawsTest` (`lateEditsLeaveTheTypedWordAndWhatFollows`); test trong `CodeTest`
  (`aCompletionTypedBeforeItWasResolvedGetsItsImportWhenTheAnswerComes`).
- **Snippet được đọc, không làm phẳng.** `Snippet.parse` đọc cú pháp snippet của giao thức bằng tay và không bao giờ
  lỗi (phần không đọc được thì là chữ): điểm dừng, placeholder lồng nhau, lựa chọn (lấy cái đầu), biến (giá trị mặc
  định, không có thì rỗng) và ký tự thoát. Một điểm dừng viết lại thì lặp lại placeholder đầu tiên của nó; điểm dừng
  nằm trong chính placeholder của nó thì rỗng. `Lsp.Completion.insert` là chữ của snippet và `stops` là các chỗ Tab
  đi qua (rỗng khi điểm dừng duy nhất là cuối), thay cho `Lsp.flatten`. Luật trong `SnippetLawsTest` (chữ thường đọc ra
  chính nó; snippet ghép từ các phần đọc ra đúng chữ của chúng, điểm dừng đánh số tăng dần với điểm cuối đứng cuối,
  các khoảng của một điểm dừng theo thứ tự và chứa cùng một chữ).
- **Tab đi qua các chỗ của snippet.** Chọn một mục có điểm dừng thì chỗ đầu tiên được bôi đen và `Code.State` giữ một
  `Tabstops` (thuần: khoảng đầu tiên của mỗi điểm dừng theo thứ tự ghé, và người dùng đang ở chỗ nào). Khi nó còn và
  không có danh sách nào mở, editor nhường Tab (`Code.NextStop`), Shift-Tab (`Code.PreviousStop`) và Escape
  (`Code.Dismiss`) cho nó; Tab ở chỗ cuối đặt con trỏ ở đó và kết thúc, con trỏ rời khỏi snippet cũng vậy. Mỗi lần sửa
  mang nó qua `Delta` của lần sửa (`Tabstops.through`): chỗ đang đứng nhận chữ gõ ở hai đầu, các chỗ khác thì không;
  import đến muộn dịch nó nguyên khối (`Tabstops.shifted`). Điểm dừng viết nhiều lần chỉ được chọn ở chỗ đầu tiên:
  editor chỉ có một vùng chọn nên các bản lặp không được gõ cùng lúc. Luật trong `TabstopsLawsTest`; qua phím Tab thật
  trong `CodeTest` (`aSnippetSelectsItsPlacesOneTabAtATime`).
- **Lệnh của một mục.** `Lsp.Completion.command` giữ tên lệnh mà mục mang theo. Sau khi gõ xong, lệnh kết thúc bằng
  `triggerParameterHints` hỏi chữ ký của lời gọi vừa mở (khi Settings bật hiện chữ ký lúc gõ), còn
  `editor.action.triggerSuggest` liệt kê gợi ý lần nữa; lệnh chỉ dành cho server thì không chạy. Câu trả lời chữ ký
  được nhận khi con trỏ đang ở chỗ mục vừa gõ đặt nó, kể cả trước khi editor báo lại (`Pad.Model.found`). Test trong
  `CodeTest` (`aCompletionThatAsksForTheSignatureShowsItInsideTheCall`).
