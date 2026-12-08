# 95. Thêm MCP server, giữ bí mật của nó ngoài file

> Bản đọc tiếng Việt của [0095-mcp-connect.md](0095-mcp-connect.md). Sửa bản này thì sửa bản kia trong cùng commit.

- **Ngày:** 2026-12-08
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Menu + của phần Customize thêm MCP server từ một ô chữ tự do (`NewParts.server`) và ghi nó thành chữ thường vào `~/.lotuspad/mcp.json`, cả token, chỉ ở phạm vi người dùng, và chưa bao giờ thử kết nối. Chủ dự án muốn việc thêm server vừa dễ (dán gì cũng chạy) vừa an toàn (không bao giờ ghi bí mật thành chữ thường vào file cấu hình). Marketplace để ngoài, vì nó mới là bản xem trước. Quyết định này dựa trên một cấu hình agent cho mọi nhà cung cấp ([0082](0082-one-agent-setup.vi.md)) và plugin của agent ([0067](0067-agent-plugins.vi.md)).

## Quyết định

**Một port kho bí mật, `lotus.agent.secrets.Secrets`.** Nó có `put`, `get`, `delete` theo `(service, account)`, và `where()`, dòng chữ UI hiện ra. `Secrets.platform(settings)` chọn kho ở lần gọi đầu, không sớm hơn:

- **macOS:** login keychain, dạng generic password với service là `lotuspad:<service>` (`Keychain`). Nó gọi Security.framework ngay trong tiến trình qua FFM (`SecKeychainAddGenericPassword`, `…FindGenericPassword`, `…ItemModifyAttributesAndData`, `…ItemDelete`). Các hàm cũ này nhận chuỗi C kèm độ dài; dùng `SecItem*` thì phải dựng CFDictionary cho cùng việc.
- **Windows:** Credential Manager (`CredentialManager`) qua advapi32 (`CredWriteW`, `CredReadW`, `CredDeleteW`, `CredFree`). Credential loại `CRED_TYPE_GENERIC`, target `lotuspad:<service>/<account>`, lưu cho người dùng trên máy này. Giá trị dài quá 2560 byte bị từ chối, kèm thông báo nói rõ và gợi ý để giá trị trong file.
- **Linux:** Secret Service, qua libsecret ngay trong tiến trình khi nạp được `libsecret-1.so.0` (`LibSecret`, schema `org.lotuspad.Secret`), nếu không thì qua `secret-tool` trên `PATH`, giá trị đưa vào stdin của nó (`SecretTool`). Cả hai cất một mục dưới các thuộc tính `service = lotuspad:<service>` và `account`, và libsecret tìm mục chỉ theo thuộc tính (`SECRET_SCHEMA_DONT_MATCH_NAME`), nên cách này đọc được những gì cách kia đã cất; mục mà libsecret cất trước đây dưới `service` không có tiền tố vẫn được đọc và xoá. Đầu ra của `secret-tool` được đọc trên luồng riêng trong khi lời gọi chờ tối đa 30 giây, nên `secret-tool` bị treo làm lời gọi thất bại thay vì chặn mãi. Mỗi cách chỉ được dùng khi lần tra đầu có trả lời, nên máy không có session bus rơi xuống phương án dự phòng.
- **Dự phòng:** `~/.lotuspad/secrets.json` với mode 600 (`FileSecrets`). File được đặt lại về chỉ chủ sở hữu nếu mode của nó bị nới. Nó không mã hoá, và nói thẳng điều đó: `where()` là "a file only you can read".

Giá trị không bao giờ nằm trong tham số của một tiến trình, nơi `ps` nhìn thấy. Gói là `lotus.agent.secrets`, cạnh `setup`, vì cả phần giải tham chiếu lúc chạy (`setup`) lẫn hộp thoại (`lotus.pad`) đều dùng nó, và nó là lớp vỏ OOP bọc tài nguyên native. `setup` vẫn thuần trừ `SetupStore`, còn `scope` chỉ dành cho AgentScope. Test dùng `Secrets.memory()`. Kho của hệ thống chỉ được kiểm tra khi có `-Dlotus.secrets.real=true`, nên CI không bao giờ bật hộp hỏi keychain.

**Tham chiếu thay cho giá trị (`lotus.agent.References`, thuần).** Giá trị biến môi trường hay header có thể là `${secret:<name>}`, `${env:VAR}`, `${VAR}` hoặc `${VAR:-default}`. Một tham số dòng lệnh hay địa chỉ có thể chứa `${secret:<name>}`, và chỉ loại đó: các tham chiếu khác ở đây được giữ nguyên, để chương trình đọc nó tự xử lý. Chúng chỉ được giải khi một lần chạy bắt đầu, từ các hàm tra được truyền vào. Kết quả là một server đã sẵn sàng, hoặc danh sách những tên nó thiếu (`secret:<name>`). Bí mật được cất dưới service `mcp`, mỗi cái mang tên trong namespace của server sở hữu nó (`References.Namespace`): `<namespace>/<server>/<KEY>`, trong đó namespace là `user` cho file của người dùng, `project@<key>` cho `.mcp.json` của dự án, `local@<key>` cho file Local và `plugin@<id>` cho server của plugin (khoá là `McpScope.key`, xem bên dưới). Namespace, tên server và khoá chỉ gồm chữ, số, `.`, `_`, `@` và `-`, nên tên đọc lại được trọn vẹn và chỉ tách được một cách.

Một server chỉ giải được bí mật của chính nó: `References.resolve(server, namespace, lookup)` không tra `${secret:…}` nào nằm ngoài `<namespace>/<server>/`, và bỏ server ra kèm `secret:<name> (not <server>'s)`. Nhờ vậy `.mcp.json` của một dự án đã tin không thể trao cho server `evil` token `user/github/GITHUB_TOKEN` của người dùng, cũng không thể trao cho một server dự án tên `github` token của phạm vi khác. `SetupStore.resolved` làm việc này cho mọi lần chạy: nguồn gốc của mỗi mục cho biết namespace của nó (`SetupStore.namespace`); thư mục chạy và môi trường của Codex sau đó chỉ còn những server đã được kiểm, nên chúng giải bằng hàm tra thường. Tên có từ trước khi có namespace, `<server>/<KEY>`, vẫn giải được cho server cùng tên trong file của người dùng và file Local, hai nơi chỉ người dùng ghi; trong file của dự án chúng bị coi là của server khác (`Namespace.legacy`), và bí mật đó phải được thêm lại. Chúng không bị đổi tên trong kho, vì file Local của một dự án khác có thể đang dùng chung.

Mỗi nơi nhận giá trị đã giải theo một cách:

- **Agent của chính Lotuspad** giải các server của nó trước khi kết nối.
- **Claude Code:** thư mục chạy dùng chung ([0082](0082-one-agent-setup.vi.md)) chỉ giữ tham chiếu, nên khoá và các file của nó không bao giờ chứa giá trị. Mỗi tiến trình Claude Code có bản `mcp.json` đã giải riêng, ghi với mode 600 trong chính thư mục chạy đó dưới một tên riêng, và bị xoá khi tiến trình kết thúc (`ClaudeCode.Launch`, `SetupStore.claudeLaunch`): xoá ngay, sau khi chờ, khi Lotuspad dừng hay thay tiến trình và trong `ClaudeCode.close` (shutdown hook gọi hàm này, nên JVM không thể dừng trước), còn lại thì ở `Process.onExit`. Bản sót lại sau một lần sập hay `kill -9` được dọn ở lần mở sau: `SetupStore.sweep` xoá các `run/claude/*/mcp-*.json` cũ hơn một phút, để bản mà một Lotuspad khác đang khởi động tiến trình với nó vẫn còn. Bản này không bị xoá ngay khi Claude Code đã đọc xong: không có tín hiệu nào báo đúng lúc đó, và nó có thể đọc lại file để nối lại một server. Việc có khởi động lại hay không được quyết bằng các cờ dùng chung, nên đổi giá trị bí mật không làm phiên khởi động lại.
- **Codex** nhận tên, không bao giờ nhận giá trị. Trong `config.toml`, một biến stdio có tham chiếu thành `env_vars = ["KEY"]`, một header có tham chiếu thành `env_http_headers = {H = "LOTUS_MCP_<SERVER>_HEADER_<H>"}`. Giá trị được đặt vào môi trường của tiến trình Codex khi nó khởi động (`Projection.forwarded`, `Projection.forwarding`, `Codex.at(home, env)`), trước `PATH` và `CODEX_HOME` của chính Codex, nên không bao giờ thay được hai biến này. `env_vars` chuyển tiếp một biến dưới đúng tên của nó, nên hai server không thể mỗi cái có `GITHUB_TOKEN` riêng: server sau mà biến của nó đã được server khác chuyển tiếp với giá trị khác sẽ bị bỏ ra kèm ghi chú (`b: Codex gives one value of GITHUB_TOKEN to every server, and a has it`); cũng vậy với server có biến mà Codex hay hệ thống đọc (`PATH`, `HOME`, `OPENAI_*`, `CODEX_*`, `LD_*`, `DYLD_*` và tương tự, `Projection.codexOwn`), server có tên biến môi trường không hợp lệ, và server có hai header sẽ đi chung một biến. Các nơi nhận khác vẫn nhận server đó.
- Server có bí mật trong tham số hay địa chỉ được giải cho agent của Lotuspad và Claude Code như mọi server khác; Codex đọc tham số và địa chỉ đúng như đã viết, nên server đó bị bỏ khỏi file của Codex kèm ghi chú.
- **OpenCode** đọc MCP server của riêng nó và không nhận gì từ Lotuspad, như trước.

Server có tham chiếu không giải được thì không được khởi động. Lần chạy được báo một lần, kèm tên server và thứ nó thiếu (`SetupStore.missing`, `AgentEvent.Note`), và agent của Lotuspad hiện server đó là lỗi với lý do này. Bí mật mà kho không đọc được (keychain đang khoá, bị từ chối quyền) được báo đúng như vậy bằng lời của kho, `secret:<name> (unreadable: …)` (`References.Lookup.unreadable`), thay vì đòi thêm một bí mật vẫn đang có.

**Phạm vi (`lotus.agent.setup.McpScope`).**

- **User:** `~/.lotuspad/mcp.json`, cho mọi dự án.
- **Project:** `<root>/.mcp.json`, chia sẻ qua git. Nó từ chối giá trị bí mật và chỉ ghi tham chiếu.
- **Local:** dự án này, chỉ cho người dùng này, trong `~/.lotuspad/projects/<key>/mcp.json`. Khoá (`McpScope.key`) là 12 byte đầu của SHA-256 đường dẫn chuẩn của dự án (`McpScope.canonical`): đường dẫn thật đã đi qua các link, và với một git worktree liên kết thì là đường dẫn của worktree chính, nên phiên chạy trong worktree hay qua link vẫn tìm thấy đúng server Local và bí mật. Thư mục tạo theo khoá cũ, tức hash của đường dẫn như được đưa vào, vẫn được đọc khi thư mục mới chưa có. Nó nằm trong thư mục cài đặt chứ không trong `.lotuspad` của dự án, thư mục mà một nhóm có thể commit; git không bao giờ thấy nó.

Server Local được tính dù dự án có được tin hay không, vì đó là của chính người dùng. Chúng được ưu tiên hơn server Project và User cùng tên (`Origin.LOCAL`, `AgentSetup.Whose.LOCAL`).

**Hộp thoại (`McpDraft`, thuần; `McpForm`, giao diện và máy trạng thái).**

- **Paste** đọc dòng lệnh (các từ `NAME=value` ở đầu, hoặc `claude mcp add` và `codex mcp add` với `-e`, `-H`, `-s`, `--transport`), địa chỉ `http(s)`, hoặc JSON như README hay ghi: `{"mcpServers": …}`, `{"name": {…}}`, hay một server. Nó tách những gì đọc được ra các ô vẫn sửa được, và đoán tên từ gói hoặc host. Dán xong mà có bí mật, trong biến, tham số hay địa chỉ, thì ô Paste được xoá trống, để bí mật chỉ còn hiện dạng che. Một thay đổi được coi là dán trừ khi nó chỉ thêm hay xoá một ký tự (`McpForm.keystroke`), nên thay một vùng chọn bằng đoạn văn dài bao nhiêu cũng tính.
- **Runs as:** lệnh cục bộ (Command và Arguments) hoặc địa chỉ từ xa (Address; SSE khi đường dẫn kết thúc bằng `/sse`).
- **Biến:** bảng biến môi trường, hoặc header với địa chỉ. Tên khớp TOKEN, KEY, SECRET, PASSWORD, AUTH, BEARER, hoặc giá trị trông như token, thì được che (nút mắt để xem) và mặc định vào kho. Mỗi dòng có công tắc để giữ trong file thay vào đó. Tên biến phải là tên biến hợp lệ (`[A-Za-z_][A-Za-z0-9_]*`), tên header gồm chữ, số, `-`, `_`, `.` và `@`, để `${secret:…}` đọc lại trọn tên bí mật; tên khác bị từ chối kèm thông báo.
- **Tham số và địa chỉ:** cùng phép thử đó tìm bí mật ở đây (`McpDraft.inline`): một cờ có tên dạng bí mật kèm giá trị (`--api-key sk-…`, `--token=…`), một từ bắt đầu như token, và trong query của địa chỉ một tham số có tên dạng bí mật hay giá trị bắt đầu như token (`?apiKey=…`). Chúng được che trong ô nhập (nút mắt để xem) và trong Will run, rồi vào kho dưới tên `ARG_<FLAG>`, `ARG_<n>` hay `QUERY_<PARAM>`, còn file nhận `${secret:…}` thay chỗ. Một công tắc giữ chúng trong file thay vào đó, điều mà Project từ chối.
- **Will run** hiện đúng lệnh sẽ chạy, bí mật thay bằng `••••`. Cảnh báo, không chặn, hiện khi gặp `npx -y`, `uvx`, `bunx`, `pipx run`, `pnpm dlx`, `docker run` và `curl` hay `wget` nối vào shell. Giá trị giữ chỗ còn sót từ README (`<your-key>`) bị từ chối.
- **Add** kết nối trước bằng client của agent (`McpProbe`: transport stdio của MCP SDK có giữ stderr, hoặc builder của AgentScope cho HTTP và SSE; 20 giây; liệt kê tool; đóng), trong một command. Thành công thì hiện "Connected · N tools" kèm tên các tool, rồi lưu. Thất bại thì hiện lỗi và mấy dòng stderr cuối của server, kèm nút Save anyway. SDK ngừng đọc stderr khi stdout đóng, nên server thoát ngay có thể mất mấy dòng cuối. Các pha là một máy trạng thái có attempt token: mỗi lần sửa mở một attempt mới, nên câu trả lời cũ không thay đổi gì.
- **Lưu** kiểm tra tên còn trống trong file đích, cất bí mật dưới namespace của phạm vi cho dự án này (tính trong command, vì phải đọc đĩa), rồi ghi file. Nếu không ghi được file, mỗi bí mật đã cất được trả về giá trị cũ, hoặc bị xoá nếu trước đó chưa có. Gỡ một server, sau hộp xác nhận vốn có, sẽ tìm nó trong `.mcp.json` hoặc `.lotuspad/mcp.json` của dự án (`Customize.serverFile`), rồi xoá các bí mật thuộc về chính nó trong namespace của nó mà không server nào còn lại tham chiếu tới, trong file của người dùng, file Local của bất kỳ dự án nào, hay hai file của dự án này (`Customize.serverFiles`); bí mật của server khác mà nó tham chiếu tới thì không bao giờ bị xoá.

`NewParts.server` bị bỏ; `McpDraft` thay thế nó.

## Luật

- `SecretsLawsTest` đúng với kho giả và kho file, và với kho hệ thống khi có `-Dlotus.secrets.real=true`:
  - `get` sau `put` trả về giá trị đã put, và `put` lần hai thay giá trị lần đầu;
  - `get` sau `delete` thì rỗng, và `delete` lần hai không làm gì;
  - một `(service, account)` không bao giờ đọc được của cặp khác.
- `ReferencesLawsTest`:
  - một namespace sở hữu mọi tên nó tạo ra, và không sở hữu tên nào của namespace khác hay server khác;
  - tên có từ trước namespace chỉ thuộc về server khi `legacy` đúng;
  - bí mật không phải của server thì không bao giờ được tra, và server bị bỏ ra kèm lý do;
  - server không có tham chiếu giải ra chính nó;
  - giải là idempotent khi không còn gì để giải;
  - bí mật thiếu tự nêu tên mình, và server của nó không sẵn sàng;
  - chỉ biến môi trường, header và bí mật trong tham số hay địa chỉ thay đổi.
- `ForwardedSecretsLawsTest`: file của Codex chỉ chứa tên, không chứa giá trị, và các biến chuyển tiếp giải ra đúng giá trị như đã viết; với nhiều server có biến trùng tên, mỗi server hoặc được giữ hoặc bị bỏ, đúng một lần, server được giữ nhận đúng giá trị của chính nó, và không biến nào là biến riêng của Codex.
- `CodexTest`: biến được truyền vào không bao giờ thay `PATH` hay `CODEX_HOME` của Codex.
- `SetupSecretsTest`: Codex bỏ ra, kèm ghi chú, server có biến mà server khác đã giữ hoặc sẽ ghi đè biến riêng của nó, còn Claude Code vẫn nhận server đó.
- `ProjectionLawsTest`: `config.toml` của Codex đọc lại được đúng các server đã giao, ở dạng chuyển tiếp.
- `SetupSecretsTest`:
  - bí mật thiếu thì server bị bỏ ra và được nêu tên;
  - Claude Code nhận bản riêng mode 600, còn thư mục chạy chỉ giữ tham chiếu;
  - Codex nhận giá trị trong môi trường và tên trong file;
  - server Local chỉ được đọc cho đúng dự án của nó;
  - server của dự án không đọc được bí mật của người dùng, dù theo tên mới hay tên cũ, và dòng báo nói rõ vì sao; bí mật của server Local giải được trong dự án của nó, không giải được ở dự án khác;
  - link tới một dự án và worktree của nó có cùng khoá với dự án.
- `ClaudeCodeTest`: bản riêng của một tiến trình đã mất khi `close` trả về, kể cả khi pool chạy `onExit` đang bận.
- `SetupSecretsTest`: lượt dọn xoá bản cũ hơn tuổi cho trước, giữ bản mới và file dùng chung.
- `McpProbeLawsTest`: phần đuôi stderr giữ các dòng cuối theo thứ tự; lệnh không tồn tại và server chết giữa chừng đều thất bại kèm lý do. Server thật được kiểm tra khi có `-Dlotus.mcp.real=true`.
- `McpDraftLawsTest`:
  - JSON ở mọi dạng, và dòng lệnh có trích dẫn, đọc lại ra đúng server;
  - lưu rồi giải trong đúng namespace đã lưu thì ra đúng server đã thử, và mọi bí mật đã lưu đều thuộc về server đó;
  - file chứa tham chiếu cho mọi giá trị giữ trong kho;
  - Project từ chối đúng khi một giá trị bí mật sắp bị ghi;
  - tên dạng token giữ giá trị trong kho cho tới khi người dùng chọn khác;
  - một biến được nhận đúng khi tên của nó đặt được tên cho bí mật, và khi đó mọi bí mật đã lưu đều được tham chiếu trọn vẹn;
  - bí mật trong tham số hay địa chỉ không vào file cũng không vào Will run, lưu rồi giải ra đúng server đã thử, và nếu giữ trong file thì Project từ chối.
- `McpFormLawsTest`: câu trả lời cho attempt khác không thay đổi gì; sửa trong lúc đang thử thì bỏ câu trả lời; bí mật đã dán không bao giờ ở lại trong ô Paste, kể cả khi dán đè lên vùng chọn dài bằng hay dài hơn; thêm hay xoá một ký tự là gõ phím, ngoài ra thì không.
- `ReferencesLawsTest`: bí mật trong tham số hay địa chỉ được giải, còn tham chiếu khác ở đó giữ nguyên.
- `SecretToolTest`: `secret-tool` bị treo thì bị bỏ khi hết thời gian; những gì nó in ra được đọc; nó tìm mục theo đúng các thuộc tính mà `LibSecret` dùng để cất.
- `SetupSecretsTest`: bí mật mà kho không đọc được thì nêu lý do của kho.
- `ForwardedSecretsLawsTest`, `SetupSecretsTest`: bí mật trong tham số hay địa chỉ khiến server không được giao cho Codex, còn bản của Claude Code có nó đã giải.
- `CustomizeTest` (headless): thử, lưu, rồi gỡ và bí mật bị xoá; thất bại rồi Save anyway; Project từ chối giá trị chữ thường; server Local trùng tên với server của người dùng giữ bí mật riêng; lần lưu không ghi được file thì trả bí mật về giá trị cũ; gỡ server vẫn giữ bí mật mà server Local của dự án khác đang dùng, và không bao giờ xoá bí mật của server khác; server dự án nằm trong `.lotuspad/mcp.json` gỡ được. Ảnh từ `McpFormShots`.
