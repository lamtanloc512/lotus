# 101. Tìm web và sửa cell notebook cho agent riêng của Lotuspad

> Bản tiếng Anh dành cho agent: [0101-scope-web-search-and-notebooks.md](0101-scope-web-search-and-notebooks.md). Sửa bản này thì sửa cả bản kia trong cùng commit.

- **Ngày:** 2026-12-08
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Agent riêng của Lotuspad (backend AgentScope, `lotus.agent.scope`) chạy trên Anthropic và trên các dịch vụ tương thích OpenAI, và cần làm được những gì Claude Code làm. Nó đọc được một trang (`web_fetch`) nhưng không tìm được trên web, nên phải đoán địa chỉ hoặc trả lời theo trí nhớ của model. Nó đọc notebook Jupyter thành JSON thô và chỉ sửa được bằng `edit_file` trên JSON đó: sai một dấu nháy là hỏng file, còn việc sửa một cell không đụng tới phần còn lại thì chỉ nhờ may. Còn hai câu hỏi: agent có nhận slash command và plugin của người dùng từ bộ cài đặt chung (ADR 0082) không, và phần suy luận mà model tương thích OpenAI stream về có hiện thành thinking không.

## Quyết định

### `web_search`

- **Một tool cạnh `web_fetch` trong `WebTools`.** Nó nhận câu truy vấn và số kết quả (mặc định 8, tối đa 20) và trả về danh sách xếp hạng: một dòng đầu ghi câu truy vấn và công cụ tìm kiếm, rồi từng kết quả có số thứ tự, tiêu đề, địa chỉ và đoạn trích. Mỗi phần bị cắt (tiêu đề 200, địa chỉ 500, đoạn trích 400 ký tự), nên kết quả không bao giờ dài quá `Searches.bound(count)`. Câu trả lời của công cụ tìm kiếm chỉ được đọc tới 1 MiB, trong cùng hạn 30 giây như một lần fetch, và không đi theo redirect. Chỉ câu truy vấn rời khỏi máy.
- **Ba công cụ tìm kiếm, chọn trong Settings › Agent** (`AgentSettings.Search`, lưu trong `agent.properties` dưới khóa `search=`):
  - **DuckDuckGo** là mặc định và không cần key, nên máy mới cài cũng tìm được. Nó dùng endpoint HTML (`html.duckduckgo.com/html/?q=`). Mỗi link `result__a` cùng `result__snippet` theo sau thành một kết quả. Địa chỉ được lấy ra khỏi redirect `uddg` của DuckDuckGo, và quảng cáo (link quay về DuckDuckGo) bị bỏ. Một trang không có kết quả, hoặc mã 202, nghĩa là DuckDuckGo có thể đang tạm chặn tìm kiếm tự động: kết quả nói vậy và gợi ý hai công cụ dùng key.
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

  Output của mỗi cell bị cắt ở 2.000 ký tự, cả kết quả ở mức 50.000 của `read_file`. Với notebook, `offset` và `limit` đếm theo cell, và cuối kết quả ghi chỗ đọc tiếp. File không phải JSON của notebook thì vẫn đọc theo dòng như trước.
- **`notebook_edit` sửa một cell.** Nó thay mã nguồn của một cell (và đổi loại nếu được yêu cầu), chèn một cell mới sau cell được chỉ định (lên đầu nếu không chỉ định cell nào), hoặc xóa một cell. Cell được chỉ định bằng `cell_id` hoặc `index`.
- **Chỉ byte của cell bị sửa thay đổi.** `Notebook` không parse rồi ghi lại cả file. Một bộ quét nhỏ tìm chỗ bắt đầu và kết thúc của từng cell trong mảng `cells` cấp cao nhất, và lần sửa chỉ thay đoạn đó (cùng dấu phân cách bên cạnh, khi chèn hoặc xóa). Thứ tự khóa, thụt lề, metadata và các cell khác giữ nguyên từng byte.
  - Cell mới hoặc cell được viết lại dùng đúng thụt lề của file (lấy từ cell đầu hoặc các khóa cấp cao nhất) và thứ tự khóa của Jupyter, với escape `\u` viết hex chữ thường như Jupyter.
  - Cell mới có id tám chữ số hex khi định dạng notebook (4.5 trở lên) có id.
  - Output của cell bị thay giữ nguyên; chạy lại notebook thì output được làm mới.
- **Cùng đường đi với mọi lần sửa.** `notebook_edit` nằm trong `EDITS` (`Agents` và `Permissions`), nên chế độ Edits chạy nó không cần hỏi và quy tắc `edit:` áp dụng cho nó. Nó báo `FileChange` qua cùng listener như `edit_file`, và hook sau khi sửa cùng lỗi do language server báo đều chạy sau nó. Trong chat nó hiện như một lần sửa file: mã nguồn mới là các dòng thêm trong thẻ và trong hộp duyệt, khi xóa thì hiện "Delete cell N".

### Những gì đã kiểm tra

- **Command và plugin: không thiếu gì.** `Agents` đọc skill, command và subagent qua `SkillFiles`. `SkillFiles` đọc thư mục của người dùng, của project (`.claude` và `.lotuspad`) và của mọi plugin đang bật (đặt tên `plugin:name`, có thay `${CLAUDE_PLUGIN_ROOT}`), lọc theo công tắc dành cho agent riêng của Lotuspad (`Target.LOTUS`). Đó cũng là danh sách mà `SetupStore.read` đưa cho `Effective` và `Projection` để dùng cho Claude Code. Slash command lấy từ chính `SkillFiles` đó (`Harness.listCommands`, `Skills.invocable`) và được mở rộng thành yêu cầu gửi đi. MCP server lấy từ `setup.resolved(snapshot.effective(Target.LOTUS))`.
  - Còn một chỗ khác: hook riêng của plugin. Claude Code chạy chúng vì nó nạp cả thư mục plugin, còn agent của Lotuspad chỉ chạy hook sau khi sửa trong `~/.lotuspad/hooks.json`. Hook theo vòng đời là việc của ADR 0102.
- **Suy luận từ dịch vụ tương thích OpenAI: đã hiện sẵn.** Bộ đọc OpenAI của AgentScope chuyển `reasoning_content` (DeepSeek, DashScope) và `reasoning` (OpenRouter, vLLM, qua alias JSON) trong mỗi delta thành `ThinkingBlock`, kể cả phần chữ trong `reasoning_details` của OpenRouter. `Agents` đổi các `ThinkingBlockDeltaEvent` thành `AgentEvent.Thinking`, giống như với Anthropic. Một test stream cả hai trường từ một server loopback và thấy chúng thành một `Session.Thought` trước câu trả lời.

## Luật và test

- `NotebookLawsTest`, trên các notebook sinh ngẫu nhiên với đủ kiểu thụt lề (một dấu cách, hai, bốn, tab, một dòng) và mã nguồn có dấu nháy, escape và chữ không phải ASCII:
  - cell bị thay đọc lại đúng mã nguồn và loại, còn phần chữ trước và sau đoạn của nó không đổi;
  - thay một cell bằng chính mã nguồn và loại của nó thì được lại đúng file;
  - chèn rồi xóa cell mới thì được lại file y từng byte;
  - chèn hoặc xóa giữ nguyên chữ của mọi cell khác, đúng thứ tự;
  - id chỉ đúng cell mà chỉ số của nó chỉ.

  Trên một notebook đã lưu: cách nó được đọc, một lần sửa chỉ đổi đúng cell đó, cell mới theo bố cục của Jupyter, và xóa cell duy nhất rồi thêm cell khác.
- `SearchesLawsTest`:
  - trang DuckDuckGo, câu trả lời của Brave và của Tavily dựng từ một danh sách kết quả bất kỳ đều đọc lại đúng danh sách đó, quảng cáo bị bỏ;
  - kết quả viết ra không vượt `bound(count)` và liệt kê nhiều nhất `count` kết quả;
  - chữ không phải câu trả lời của công cụ nào thì đọc ra không có kết quả.

  Trên các câu trả lời đã lưu: trang DuckDuckGo (mười kết quả, entity đã giải mã), câu trả lời của Brave và của Tavily.
- `WebSearchTest`: từng công cụ với một server loopback (phương thức, địa chỉ, key đặt ở đâu), thiếu key, key bị từ chối mà không bị lặp lại, DuckDuckGo chặn. Một lần tìm thật trên DuckDuckGo, bỏ qua khi không có mạng.
- `ScopeParityTest`:
  - `notebook_edit` được hỏi trước ở chế độ Ask, chỉ ghi sau khi người dùng đồng ý, và được báo là một `FileChange`;
  - ở chế độ Edits nó chạy không cần hỏi;
  - `read_file` hiện các cell của notebook;
  - `reasoning_content` và `reasoning` trong stream tương thích OpenAI về thành thinking.
- `AgentSettingsLawsTest`: công cụ tìm kiếm được ghi rồi đọc lại đúng, và mọi hàm `with…` đều giữ nó.
