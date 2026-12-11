# 0125. Thời gian từng bước: mỗi mục xảy ra lúc nào và mỗi lời gọi model dùng bao nhiêu

- Trạng thái: Đề xuất
- Ngày: 2026-12-11
- Phạm vi: `lotus.agent` (`Session`, `AgentEvent`, `SessionCodec`, bộ đọc của bốn backend), lớp vỏ của Lotus Studio (`AgentMessage`, `RunPerformer`, `AnswerPerformer`, `AgentHandler`) cùng hai tab Statistics và Trajectory (ADR 0124)

## Bối cảnh

ADR 0124 cho mỗi phiên thêm hai cách đọc: Trajectory, toàn bộ quá trình chạy trên một dải các làn, và Statistics, mỗi lượt và mỗi bước một thẻ với thời gian model, token đầu tiên, tốc độ ra chữ, thời gian công cụ, context, tỉ lệ trúng cache và tổng thời gian. Phiên không ghi lại con số nào trong số đó. Nó chỉ giữ các mục theo thứ tự, số đếm của lời gọi cuối trong một `Usage`, và không có gì về thời điểm. Hai tab hiện "—" ở mọi chỗ và vẽ dải theo thứ tự ghi.

Các backend có báo phần lớn những số này, mỗi backend một kiểu và mỗi backend một phần khác nhau. Một con số phải là điều backend đã nói, không bao giờ là ước đoán (ADR 0031).

## Quyết định

### Thời gian, do lớp vỏ đóng dấu

Mỗi mục có một `Session.Stamp(began, ended)` tính bằng mili giây kể từ epoch, giữ trong `Session.times`, mỗi mục một dấu ở cùng chỉ số; `0` nghĩa là không ghi.

- `Session.apply(s, event, at)` vẫn thuần: thời gian là một tham số, phong bì của sự kiện. Lớp vỏ đặt `at` ở nơi nó nhận sự kiện: `AgentMessage.Event` của Studio mang nó, do `RunPerformer` và `AnswerPerformer` đọc từ `InstantSource` được inject khi từng sự kiện tới; dòng lệnh đóng dấu từng sự kiện khi đọc nó. `apply(s, event)` là `apply(s, event, 0)`: không có thời gian.
- Một mục bắt đầu khi sự kiện thêm nó tới. Lời gọi công cụ và sub-agent còn kết thúc, khi kết quả hoặc trạng thái cuối của chúng tới. Một steer bắt đầu khi model đọc nó (`Steered`). `Finished` kết thúc những gì còn đang chạy.
- Yêu cầu được đóng dấu khi lượt chạy của nó bắt đầu: `RunPerformer` gửi `AgentMessage.Sent(session, at)` trước khi chạy, và `Session.sent(at)` đóng dấu yêu cầu mới nhất đúng một lần.
- **Luật:** dấu thời gian không đổi khi mục của nó vẫn là cùng một instance. `sent` thay yêu cầu bằng một bản sao để giữ luật này. Mọi cache dùng lại kết quả theo danh tính của mục (phần ghi nối của codec, phần suy ra của Trajectory và Statistics) cũng so danh tính của dấu, nên một dấu đổi riêng vẫn được thấy.

### Lời gọi model, đúng như được báo

`AgentEvent.Call(id, context, cached, output, began, first, last)` là một lời gọi model: số token trong cửa sổ (gồm cả phần cache), phần đọc từ cache, số token nó viết, lúc gửi, token đầu tiên và token cuối. `-1` là số đếm không được báo, `0` là thời điểm không được báo. Các mảnh của một lời gọi gộp bằng `merge`, một monoid: con số báo sau thắng, con số không được báo giữ con số trước.

Lời gọi được lưu thành một mục của transcript, `Session.Call`, cạnh các mục của bước. Lời gọi có id thì gộp vào lời gọi cùng id trong lượt đang mở; id rỗng thì không bao giờ gộp. Hội thoại, bản replay và các view sub-agent không vẽ gì cho nó. `Usage` của cả phiên giữ nguyên và vẫn do `AgentEvent.Usage` cập nhật.

| Backend | Context | Cache | Output | Lúc gửi | Token đầu | Token cuối |
|---|---|---|---|---|---|---|
| Agent riêng của Lotuspad (AgentScope 2.0.5) | có, `ChatUsage.inputTokens` | có, `cachedTokens` | có, `outputTokens` | có, `ModelCallStartEvent.createdAt` | có, `createdAt` của sự kiện text, thinking hay tool-call đầu tiên của lời gọi | có, `ModelCallEndEvent.createdAt` |
| Claude Code, stream-json với `--include-partial-messages` | có, input, cache creation và cache read của `message_start` | có, cache read | có, `output_tokens` của `message_delta` | không: Claude Code không nói nó gửi yêu cầu lúc nào | có, lúc đọc dòng `content_block_start` hoặc `_delta` đầu tiên | có, lúc đọc `message_stop` |
| Codex app server | có, `last.inputTokens` của `thread/tokenUsage/updated` | có, `last.cachedInputTokens` | có, `last.outputTokens` | không | không | không |
| Codex `exec` | không: chỉ tổng của lượt, như trước | không | không | không | không | không |
| OpenCode (`opencode serve`) | có, input cộng cache read của `session.step.ended` | có, cache read | có, output | có, `session.step.started.started` | có, lúc đọc `session.step.first-token` | có, lúc đọc `session.step.ended` |

"Lúc đọc" là thời điểm runner nhận dòng đó, đọc ở nơi nó lấy dòng. Id của một báo cáo Codex là tổng của thread, nên một báo cáo nghe hai lần vẫn là một lời gọi. Lời gọi của sub-agent được giữ trong transcript riêng của sub-agent.

### Format 9

`SessionCodec` ghi format 9 và đọc từ 4 tới 9.

- Mục có thời gian thì đứng sau một dòng `at\tbegan\tended`, trong danh sách mục và cả trong danh sách của sub-agent. Mục không có thời gian thì không có dòng đó, nên một phiên không có thời gian được ghi như format 8, chỉ khác số phiên bản.
- Lời gọi là `item\tcall\tid\tcontext\tcached\toutput\tbegan\tfirst\tlast`, chỉ format 9 biết.
- File format 8 trở về trước đọc ra không có thời gian và không có lời gọi.
- **Luật:** giải mã một phiên đã mã hoá cho lại đúng phiên đó, cả thời gian và lời gọi.
- Ghi nối vẫn chỉ lớn bằng phần đã đổi: một khối bắt đầu ở mục đầu tiên có instance hoặc dấu thời gian đổi. Một từ được stream ghi một dòng `at` và một dòng mục, dù phiên dài bao nhiêu.

### Statistics

Theo từng bước, từ các mục `Call` của bước và các dấu thời gian:

- Context và cache: của lời gọi cuối. Tỉ lệ trúng cache: cache chia context, kẹp trong [0, 1], chỉ khi biết cả hai. "cache miss": tỉ lệ của bước rơi xuống dưới một nửa của bước trước, khi biết cả hai.
- Output: cộng qua các lời gọi của bước, chỉ khi lời gọi nào cũng báo. Thời gian model: token cuối trừ lúc gửi, cộng lại, chỉ khi lời gọi nào cũng có cả hai. Token đầu: token đầu của lời gọi đầu trừ lúc gửi của nó. Tốc độ ra chữ: output chia thời gian từ token đầu tới token cuối, chỉ khi biết cả hai và thời gian đó khác không.
- Thời gian công cụ: lúc kết thúc trừ lúc bắt đầu của mỗi lời gọi, theo dấu thời gian; của sub-agent là số giây nó làm việc.
- Thời gian của một bước chạy từ chỗ bước trước kết thúc (dấu của yêu cầu, với bước đầu) tới thời điểm muộn nhất được ghi của nó. Tổng của một lượt là tổng các bước, nên các bước lát kín lượt: **luật**, tổng các bước là lượt.
- Khi phiên nghỉ, `Usage` của phiên vẫn điền context cho bước cuối nếu không lời gọi nào báo.

### Trajectory

- Thời điểm của một dòng là dấu của mục; thời lượng của lời gọi công cụ là lúc kết thúc trừ lúc bắt đầu.
- Mỗi lời gọi model là một dòng `MODEL` trong bước của nó. Nội dung dòng là điều backend đã báo: context, phần trăm cache, output, token đầu và thời gian viết, mỗi thứ chỉ khi biết; thời lượng của nó chạy từ lúc gửi yêu cầu tới token cuối khi cả hai được ghi. Lời gọi không được báo gì thì dòng nói vậy.
- Dải đặt các dấu theo thời gian thật khi có từ hai dấu có thời gian trở lên và chúng phủ một khoảng thời gian: mỗi cột phủ một luỹ thừa của hai nhân một giây, ít nhất có thể sao cho không quá 160 cột, và ở mỗi làn ghi tên dấu đầu tiên, theo thứ tự ghi, chạm vào cột đó. Dấu model chạy từ lúc gửi (hoặc token đầu) tới token cuối, dấu công cụ từ lúc bắt đầu tới lúc kết thúc, các dấu khác là một thời điểm. Phiên không có thời gian (mọi phiên ghi trước format 9) vẫn vẽ dải theo thứ tự ghi.

### Timeline

Tab Timeline hiện plan, mà các việc trong plan không phải là bước, và view không đọc đồng hồ nào ngoài state: thời gian đã trôi của bước đang chạy không hợp với nó, nên tab giữ nguyên.

## Hệ quả

- Statistics và Trajectory hiện số thật cho các phiên ghi từ nay; phiên cũ đọc như trước, với "—" và dải theo thứ tự ghi. Fixture của test parity không có thời gian và lời gọi, nên Studio vẽ chúng như Lotuspad.
- Claude Code chạy với `--include-partial-messages`. Nó gửi một dòng `stream_event` cho mỗi mảnh được stream, bộ đọc parse và phần lớn bỏ qua; text vẫn tới nguyên vẹn từ dòng `assistant`. Cái giá là một lần parse JSON nhỏ cho mỗi mảnh, như nhau ở mọi độ dài phiên.
- Transcript dài thêm một chút: mỗi lời gọi model một mục `Call`, mỗi mục một dòng `at` trong file.
- Lời gọi của Codex có số đếm nhưng không có thời gian, nên thời gian model, token đầu và tốc độ vẫn là "—"; thời gian model và token đầu của Claude Code vẫn là "—" vì thiếu lúc gửi, nhưng tốc độ ra chữ thì biết.
- Lotuspad nhận cùng các lời gọi và không vẽ gì cho chúng; các tab của nó không đọc chúng.

## Luật và test

- `CallLawsTest`: `merge` có tính kết hợp, lời gọi rỗng là phần tử đơn vị, và con số báo sau thắng.
- `SessionTimesLawsTest`: `apply` là hàm của các đối số; mọi dấu là một thời điểm đã được đưa vào; không có thời gian thì là 0; dấu chỉ đổi cùng mục của nó; lời gọi báo theo mảnh là một mục; steer và `sent`.
- `SessionCodecTimesLawsTest` và `SessionCodecLawsTest`: format 9 đi một vòng nguyên vẹn với dấu và lời gọi ngẫu nhiên; format 8 đọc ra không có thời gian; lời gọi trước format 9 là lỗi; khối chỉ lớn bằng phần đổi; đọc các khối bằng đọc cả file.
- Theo từng backend, với các dòng ghi thật có mang usage: `ModelCallsTest` (AgentScope), `ClaudeCallsTest`, `TokenUsageLawsTest` (Codex), `OpenCodeEventsLawsTest`.
- `StatisticsLawsTest` của Studio: tổng các bước là lượt và các bước lát kín lượt; tốc độ là output chia thời gian viết và chỉ có khi biết cả hai; tỉ lệ trúng cache nằm trong [0, 1]; một phiên có thời gian được suy ra dần khi nó lớn lên bằng phiên suy ra từ đầu.
- `TrajectoryLawsTest` của Studio: thời điểm của một dòng là dấu của nó; span không bao giờ kết thúc trước khi bắt đầu; mỗi lời gọi model là một dòng `MODEL` mang điều đã được báo; dải theo thời gian thật ghi tên span đầu tiên ở mỗi cột và làn; một phiên có thời gian được suy ra dần khi nó lớn lên bằng suy ra từ đầu; dải được giữ trong lúc sự kiện tới từng cái một, ở mọi sự kiện, bằng dải suy ra từ đầu.
- `StudioTimingViewTest`: các tab hiện con số của phiên có thời gian và "—" cho phiên không có, và hội thoại không vẽ gì cho một lời gọi.

## Cái giá

- `Session.times` là một `Seq` bền vững đi cạnh các mục: một sự kiện thêm hoặc thay một dấu.
- Statistics và Trajectory chỉ suy ra lại từ mục đầu tiên có instance hoặc dấu thời gian đổi, như trước.
- Dải theo thời gian thật giữ lại, từ dải nó làm lần trước, thời điểm sớm nhất và muộn nhất của mỗi tiền tố cùng span ghi tên mỗi cột. Khi các span nó nhận được suy ra từ những span đó, nó chỉ đọc các span sau phần được giữ và các cột (tối đa 160); nó chỉ đọc lại mọi span khi thời điểm đầu của dải hoặc độ dài cột đổi, mà độ dài cột thì nhân đôi, nên việc đó hiếm.
