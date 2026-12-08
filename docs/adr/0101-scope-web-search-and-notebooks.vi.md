# 101. Tìm web và sửa cell notebook cho agent riêng của Lotuspad

> Bản tiếng Anh dành cho agent: [0101-scope-web-search-and-notebooks.md](0101-scope-web-search-and-notebooks.md). Sửa bản này thì sửa cả bản kia trong cùng commit.

- **Ngày:** 2026-12-08
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Agent riêng của Lotuspad (backend AgentScope, `lotus.agent.scope`) chạy trên Anthropic và trên các dịch vụ tương thích OpenAI, và cần làm được những gì Claude Code làm. Nó đọc được một trang (`web_fetch`) nhưng không tìm được trên web, nên phải đoán địa chỉ hoặc trả lời theo trí nhớ của model. Nó đọc notebook Jupyter thành JSON thô và chỉ sửa được bằng `edit_file` trên JSON đó: sai một dấu nháy là hỏng file, còn việc sửa một cell không đụng tới phần còn lại thì chỉ nhờ may. Còn hai câu hỏi: agent có nhận slash command và plugin của người dùng từ bộ cài đặt chung (ADR 0082) không, và phần suy luận mà model tương thích OpenAI stream về có hiện thành thinking không.

## Quyết định

### `web_search`

- **Một tool cạnh `web_fetch` trong `WebTools`.** Nó nhận câu truy vấn và số kết quả (mặc định 8, tối đa 20) và trả về danh sách xếp hạng: một dòng đầu ghi câu truy vấn và công cụ tìm kiếm, rồi từng kết quả có số thứ tự, tiêu đề, địa chỉ và đoạn trích. Mỗi phần bị cắt (tiêu đề 200, địa chỉ 500, đoạn trích 400 ký tự), nên kết quả không bao giờ dài quá `Searches.bound(count)`. Câu trả lời của công cụ tìm kiếm chỉ được đọc tới 1 MiB, trong cùng hạn 30 giây như một lần fetch, và không đi theo redirect. Chỉ câu truy vấn rời khỏi máy.
- **Ba công cụ tìm kiếm, chọn trong Settings › Agent** (`AgentSettings.Search`, lưu trong `agent.properties` dưới khóa `search=`):
  - **DuckDuckGo** là mặc định và không cần key, nên máy mới cài cũng tìm được. Nó dùng endpoint HTML (`html.duckduckgo.com/html/?q=`). Mỗi link `result__a` cùng `result__snippet` theo sau thành một kết quả. Trang được đọc một lượt từ đầu tới cuối qua các thẻ, nhớ sẵn vị trí `>`, `</a>` và `</div>` kế tiếp, nên chi phí tăng tuyến tính theo độ dài trang dù trang chứa gì (1 MiB mất chưa tới 100 ms). Địa chỉ được lấy ra khỏi redirect `uddg` của DuckDuckGo, và quảng cáo (link quay về DuckDuckGo) bị bỏ. Một trang không có kết quả, hoặc mã 202, nghĩa là DuckDuckGo có thể đang tạm chặn tìm kiếm tự động: kết quả nói vậy và gợi ý hai công cụ dùng key.
  - **Brave Search** (`api.search.brave.com/res/v1/web/search`, key trong header `X-Subscription-Token`) và **Tavily** (`POST api.tavily.com/search`, key dạng bearer token) đều dùng key của người dùng.
- **Key là bí mật, không phải cài đặt.** Key được giữ trong kho bí mật của ADR 0095 (`Secrets`: keyring của hệ thống, không có thì `secrets.json` mode 600), dưới service `lotuspad.web-search` với account là tên công cụ. Nó không bao giờ nằm trong `agent.properties`. `Agents.of` đưa cho `WebTools` một cách tra vào `Secrets.platform`, đọc ở mỗi lần tìm. Keyring đang khóa thì coi như chưa có key, và kết quả nói rõ đặt key ở đâu. Key chỉ đi vào header hoặc body của chính request đó. Mã 401 hoặc 403 được báo là key bị từ chối, và nội dung lỗi của công cụ dùng key không được lặp lại.
- **Lõi thuần.** `Searches` dựng request cho từng công cụ, đọc câu trả lời của từng công cụ và viết ra danh sách. `WebTools` chỉ gửi và đọc.
- **Xin phép như `web_fetch`.** Tool này không nằm trong `READS` lẫn `EDITS`: chế độ Ask và Edits hỏi trước, Plan từ chối, Auto chạy luôn. "Always allow" thêm `tool:web_search`.
- **Không dùng tool web search chạy phía server của Anthropic.** AgentScope 2.0.5 chỉ gửi cho Anthropic các tool tự định nghĩa, mỗi tool có input schema (`AnthropicToolsHelper`). Bộ đọc câu trả lời của nó chỉ giữ khối text, `tool_use` và thinking, nên `server_tool_use` và `web_search_tool_result` sẽ bị bỏ. Khi đó chúng không được gửi lại ở request sau, trong khi API cần chúng cho trích dẫn và phần nội dung mã hóa của kết quả. Gửi tool qua tham số body phụ thì đụng với mảng `tools` mà AgentScope tự ghi. Muốn làm gọn thì AgentScope phải hỗ trợ server tool. Tới lúc đó, Anthropic dùng cùng `web_search` như mọi provider khác.

### Notebook

- **`read_file` trên file `.ipynb` hiện các cell.** Mỗi cell có chỉ số (từ 0), id, loại, số lần chạy, mã nguồn, và output dạng chữ:
  - text của stream;
  - `text/plain` của kết quả, hoặc tên các loại media khác;
  - tên, giá trị và traceback của lỗi, bỏ màu ANSI.

  Output của mỗi cell bị cắt ở 2.000 ký tự, và cả kết quả không bao giờ dài quá 50.000 ký tự của `read_file`: cell nào dài quá chỗ còn lại thì là cell cuối được hiện, bị cắt ngay bên trong (mã nguồn, và output tới một phần tư chỗ còn lại), có ghi rõ chỗ cắt. Với notebook, `offset` và `limit` đếm theo cell, và cuối kết quả ghi chỗ đọc tiếp. File không phải JSON của notebook thì vẫn đọc theo dòng như trước.
- **`notebook_edit` sửa một cell.** Nó thay mã nguồn của một cell (và đổi loại nếu được yêu cầu), chèn một cell mới sau cell được chỉ định (lên đầu nếu không chỉ định cell nào), hoặc xóa một cell. Cell được chỉ định bằng `cell_id` hoặc `index`.
- **Chỉ byte của cell bị sửa thay đổi.** `Notebook` không parse rồi ghi lại cả file. Một bộ quét nhỏ tìm chỗ bắt đầu và kết thúc của từng cell trong mảng `cells` cấp cao nhất, và của từng khóa trong một cell.
  - Thay cell chỉ đổi những thành phần cần đổi: `source`, và khi đổi loại thì `cell_type` cùng các khóa loại mới cần hoặc cấm. Mọi thành phần khác giữ nguyên chữ, kể cả số viết thế nào giữ thế ấy (`1e-05` vẫn là `1e-05`). Thay bằng đúng nội dung cell đang có thì không đổi gì.
  - Cell thành code thì bỏ `attachments`, và thêm `outputs: []` cùng `execution_count: null` nếu chưa có; cell thôi là code thì bỏ `outputs` và `execution_count`.
  - Chèn hoặc xóa chỉ đổi đoạn của một cell và dấu phân cách bên cạnh. Thứ tự khóa, thụt lề, metadata và các cell khác giữ nguyên từng byte.
  - Phần được viết ra dùng thụt lề của file (lấy từ cell đầu hoặc các khóa cấp cao nhất), kiểu xuống dòng của file (theo dòng đầu tiên, nên notebook CRLF vẫn là CRLF), thứ tự khóa đã sắp của Jupyter, và escape `\u` viết hex chữ thường như Jupyter.
  - Các số mà JSON không có tên (`NaN`, `Infinity`, `-Infinity`), vốn do `json` của Python viết ra, được đọc như số. File vẫn không đọc được thành JSON thì được để nguyên, và tool nói rõ như vậy.
  - Cell được viết ra được kiểm tra trước khi ghi file: loại cell hợp lệ, metadata là object, mã nguồn là chuỗi hoặc danh sách dòng, có id khi định dạng (4.5 trở lên) có id, và chỉ có các khóa loại đó cho phép. Lần sửa nào làm cell không hợp lệ thì bị từ chối kèm lý do.
  - Cell mới có id tám chữ số hex khi định dạng notebook có id. Cell được thay mà chưa có id trong định dạng đó (notebook nâng lên 4.5 nhưng không thêm id) cũng được cấp id: lần thay làm cell hợp lệ, thay vì bị từ chối vì một lỗi không do nó gây ra.
  - Output của cell bị thay giữ nguyên; chạy lại notebook thì output được làm mới.
- **Cùng đường đi với mọi lần sửa.** `notebook_edit` nằm trong `EDITS` (`Agents` và `Permissions`), nên chế độ Edits chạy nó không cần hỏi và quy tắc `edit:` áp dụng cho nó. Nó báo `FileChange` qua cùng listener như `edit_file`, và hook sau khi sửa cùng lỗi do language server báo đều chạy sau nó. Trong chat nó hiện như một lần sửa cell:
  - Khi lời gọi tới, trước khi chạy, agent của Lotuspad đọc notebook và thêm hai trường vào input mà chat hiện (không phải vào thứ model gửi): `cell`, tức lần sửa và cell của nó theo vị trí, id và loại ("Replace cell 2 · id c9d0e1f2 · code, as raw", "Insert a code cell after cell 0 · …", "Insert a code cell first", "Delete cell 2 · …"), và `old_source`, mã nguồn bị thay hoặc bị xóa, cắt còn 2.000 dòng (đúng số dòng một thẻ hiện) và 50.000 ký tự. Nếu model tự gửi các trường cùng tên thì chúng bị bỏ trước, nên thẻ không bao giờ hiện lời model tự nói về cell. Ước lượng context đếm input không có hai trường này (`CellEdit.sent`), đúng như model đã gửi.
  - Cell mà thẻ nêu chính là cell tool sửa, nếu không thì lời gọi bị từ chối. Mọi lời gọi trong một bước đều kết thúc trước khi lời gọi đầu tiên chạy, nên một lời gọi trước có thể dời hoặc viết lại cell mà thẻ của lời gọi sau đã nêu (chèn một cell, rồi thay `index 2`). Khi xem trước một lời gọi, `ProjectTools` giữ id và SHA-256 mã nguồn của cell được nêu (`Notebook.Seen`), theo notebook và theo `cell_id` hoặc `index` được nêu. Khi lời gọi chạy, cell tìm thấy ở đó phải khớp với một bản đã giữ cho tên đó; nếu không, không ghi gì cả và tool báo cell đã bị dời hoặc đổi, để model đọc lại và nêu lại cell. Cell nêu theo id thì được tìm đúng dù một lần chèn đã dời nó. Lời gọi của subagent cũng được xem trước và kiểm tra như vậy; lời gọi không có thẻ xem trước (gọi thẳng trong test) chạy mà không kiểm tra, và kho giữ tối đa 256 tên.
  - Cell nằm cạnh một phần tử của `cells` không phải object được xem trước từ chính cell mà lần sửa tìm thấy, nên thẻ không bao giờ trống trong khi lần sửa vẫn ghi.
  - Hộp duyệt và thẻ hiện `cell`, rồi diff giữa `old_source` và mã nguồn mới: khi xóa thì mọi dòng là dòng bị bỏ, khi chèn thì mọi dòng là dòng thêm.
  - `edit_mode` được đọc theo một quy tắc duy nhất, `lotus.agent.CellEdit.named`, ở cả tool lẫn thẻ: không có hoặc để trống là replace, còn lại là tên đó sau khi bỏ khoảng trắng hai đầu và không phân biệt hoa thường.

### Những gì đã kiểm tra

- **Command và plugin: không thiếu gì.** `Agents` đọc skill, command và subagent qua `SkillFiles`. `SkillFiles` đọc thư mục của người dùng, của project (`.claude` và `.lotuspad`) và của mọi plugin đang bật (đặt tên `plugin:name`, có thay `${CLAUDE_PLUGIN_ROOT}`), lọc theo công tắc dành cho agent riêng của Lotuspad (`Target.LOTUS`). Đó cũng là danh sách mà `SetupStore.read` đưa cho `Effective` và `Projection` để dùng cho Claude Code. Slash command lấy từ chính `SkillFiles` đó (`Harness.listCommands`, `Skills.invocable`) và được mở rộng thành yêu cầu gửi đi. MCP server lấy từ `setup.resolved(snapshot.effective(Target.LOTUS))`.
  - Còn một chỗ khác: hook riêng của plugin. Claude Code chạy chúng vì nó nạp cả thư mục plugin, còn agent của Lotuspad chỉ chạy hook sau khi sửa trong `~/.lotuspad/hooks.json`. Hook theo vòng đời là việc của ADR 0102.
- **Suy luận từ dịch vụ tương thích OpenAI: đã hiện sẵn.** Bộ đọc OpenAI của AgentScope chuyển `reasoning_content` (DeepSeek, DashScope) và `reasoning` (OpenRouter, vLLM, qua alias JSON) trong mỗi delta thành `ThinkingBlock`, kể cả phần chữ trong `reasoning_details` của OpenRouter. `Agents` đổi các `ThinkingBlockDeltaEvent` thành `AgentEvent.Thinking`, giống như với Anthropic. Một test stream cả hai trường từ một server loopback và thấy chúng thành một `Session.Thought` trước câu trả lời.

## Luật và test

- `NotebookLawsTest`, trên các notebook do chính test viết ra theo cách `json` của Python viết (không dùng bộ viết của `Notebook`): một dấu cách, hai, bốn, tab hoặc một dòng; chỉ ASCII hoặc không; LF hoặc CRLF; định dạng 4.0 tới 4.5, chỉ có id từ 4.5; `NaN`, `Infinity`, `1e-05`, `1E+300` và số nguyên dài trong metadata và output; cell code có output, cell markdown có attachment; mã nguồn có ký tự điều khiển, dấu nháy, escape, cặp surrogate và mọi chuỗi hợp lệ:
  - mọi notebook sinh ra đều hợp lệ, để các luật bắt đầu từ notebook hợp lệ;
  - cell bị thay đọc lại đúng mã nguồn và loại, phần chữ trước và sau đoạn của nó không đổi, các thành phần khác của nó giữ nguyên chữ, và notebook vẫn hợp lệ với kiểu xuống dòng của nó;
  - thay một cell bằng chính mã nguồn và loại của nó thì được lại đúng file;
  - chèn cho ra notebook hợp lệ, cell mới có id đúng khi định dạng có id, và xóa nó đi thì được lại file y từng byte;
  - chèn hoặc xóa giữ nguyên chữ của mọi cell khác, đúng thứ tự;
  - id chỉ đúng cell mà chỉ số của nó chỉ;
  - thứ `read_file` hiện không bao giờ dài quá số ký tự được cho (1.000 tới 60.000), kể cả khi có một cell tới 50.000 ký tự.

  Trên một notebook đã lưu: cách nó được đọc, một lần sửa chỉ đổi đúng cell đó, cell mới theo bố cục của Jupyter, xóa cell duy nhất rồi thêm cell khác, hộp duyệt ghi gì cho từng chế độ, một cell 200.000 ký tự bị cắt về giới hạn, notebook CRLF vẫn là CRLF, notebook có `NaN` vẫn đọc được và cell mới vẫn có id, JSON không đọc được thì để nguyên, khóa của cell theo loại mới cả hai chiều, và số trong cell bị thay giữ đúng cách viết.
- `NotebookPreviewTest`: chèn rồi thay `index 2` trong cùng một bước thì lần thay bị từ chối và không ghi gì; cell nêu theo id vẫn được tìm đúng sau một lần chèn; cùng một cell bị viết lại hai lần trong một bước thì lần thứ hai bị từ chối; `cell` và `old_source` do model gửi bị bỏ dù có xem trước hay không; cell cạnh một phần tử không phải object được xem trước theo id lẫn theo chỉ số; `old_source` cắt còn 2.000 dòng và 50.000 ký tự; và các luật: cell trông như nhau với thẻ của nó đúng khi mã nguồn như nhau, và cell được thay mà chưa có id trong định dạng 4.5 trở nên hợp lệ với id mới. `CellEditLawsTest`: `sent` của `shown` bằng độ dài thứ model đã gửi.
- `SearchesLawsTest`:
  - trang DuckDuckGo, câu trả lời của Brave và của Tavily dựng từ một danh sách kết quả bất kỳ đều đọc lại đúng danh sách đó, quảng cáo bị bỏ;
  - kết quả viết ra không vượt `bound(count)` và liệt kê nhiều nhất `count` kết quả;
  - chữ không phải câu trả lời của công cụ nào thì đọc ra không có kết quả.

  Trên các câu trả lời đã lưu: trang DuckDuckGo (mười kết quả, entity đã giải mã), câu trả lời của Brave và của Tavily. Bảy trang 1 MiB cố tình gây khó (dấu `result__a` không nằm trong thẻ, link không bao giờ đóng, hàng nghìn `<` không có `>`) mỗi trang đọc xong chưa tới 50 ms.
- `WebSearchTest`: từng công cụ với một server loopback (phương thức, địa chỉ, key đặt ở đâu), thiếu key, key bị từ chối mà không bị lặp lại, DuckDuckGo chặn. Một lần tìm thật trên DuckDuckGo, bỏ qua khi không có mạng.
- `ScopeParityTest`:
  - `notebook_edit` được hỏi trước ở chế độ Ask, input mà chat hiện có `cell` và `old_source`, chỉ ghi sau khi người dùng đồng ý, và được báo là một `FileChange`;
  - ở chế độ Edits nó chạy không cần hỏi;
  - `read_file` hiện các cell của notebook;
  - `reasoning_content` và `reasoning` trong stream tương thích OpenAI về thành thinking.
- `HarnessTest` (Lotuspad): hộp duyệt khi xóa ghi rõ cell và hiện toàn bộ mã nguồn của nó; khi thay thì hiện diff; `notebookLines` đọc từng chế độ theo quy tắc của `CellEdit`.
- `AgentSettingsLawsTest`: công cụ tìm kiếm được ghi rồi đọc lại đúng, và mọi hàm `with…` đều giữ nó.
