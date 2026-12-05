# 67. Plugin, skill và MCP server của agent

> Bản đọc tiếng Việt của [0067-agent-plugins.md](0067-agent-plugins.md). Sửa cả hai trong cùng một commit.

- **Ngày:** 2026-12-05
- **Trạng thái:** Chấp nhận
- **Bối cảnh:** Agent vốn đã đọc được skill, command tuỳ chỉnh, subagent và MCP server từ các tệp, nhưng người dùng phải tự biết mỗi tệp đặt ở đâu và tự viết bằng tay. Nhiều plugin và marketplace đã được viết cho các coding agent khác theo một dạng chung. Lotuspad cần cài được chúng, cho thấy agent được dùng gì trong thư mục của session đang hiện, và cho người dùng thêm một server, một skill, một command, một subagent hay một plugin ngay từ panel.

## Quyết định

**Plugin là gì.** `Plugins` đọc dạng mà các agent khác dùng chung, bằng hàm thuần. Nó nêu mọi lỗi cùng một lúc và không bao giờ ném exception.

- Một plugin là một thư mục có thể có `.claude-plugin/plugin.json`, cùng các phần của nó trong những thư mục quen thuộc: `skills/<name>/SKILL.md`, `commands/*.md`, `agents/*.md` và `.mcp.json`.
- Một marketplace là một thư mục, thường là một git repository, có `.claude-plugin/marketplace.json`. Nó liệt kê các plugin và nơi mỗi cái đến từ đâu: một thư mục trong nó, hoặc một git repository.
- Mọi đường dẫn đều nằm trong thư mục của nó.
- Lotuspad dùng skill, command, subagent và MCP server của một plugin. Hook, language server, output style và phần còn lại được nêu là không dùng.
- Các phần của một plugin được đặt tên theo nó. Với plugin `acme`, skill `review` là `acme:review`, command `fix` là `/acme:fix`, và MCP server `db` là `plugin:acme:db`.
- `${CLAUDE_PLUGIN_ROOT}` trong một phần trở thành thư mục của plugin, và `${CLAUDE_PLUGIN_DATA}` trở thành một thư mục riêng của plugin, tồn tại qua các lần cập nhật.

**Nơi lưu.** `PluginStore` giữ những gì người dùng đã thêm trong `~/.lotuspad/plugins`:

- `plugins.json` (`PluginIndex`, một value có các luật) liệt kê các marketplace và các plugin đã cài, mỗi cái kèm việc nó đang bật hay không.
- Marketplace lấy từ git nằm trong `markets/<name>`. Một marketplace trong một thư mục trên máy này được đọc ngay tại chỗ.
- Mỗi plugin nằm trong `installed/<marketplace>/<name>`. Những gì nó lưu nằm trong `data/<marketplace>/<name>`.
- Một lần cài sao chép vào một thư mục staging, trong giới hạn 64 MB và 10.000 tệp, rồi đọc và kiểm tra plugin tại đó. Chỉ sau đó nó mới chuyển plugin vào chỗ và ghi index. Một lần cài thất bại không động tới những gì đã có.
- `PluginStore.add(text)` nhận những gì người dùng gõ:
  - `owner/repo` hoặc một địa chỉ git được thêm như một marketplace;
  - một thư mục có `marketplace.json` được thêm như một marketplace;
  - mọi thư mục khác được cài như một plugin;
  - mọi thứ còn lại bị từ chối kèm lý do.
- Các phần của những plugin đang bật được gộp vào các phần của người dùng và của dự án. Agent đọc chúng trong Lotuspad cũng như trên dòng lệnh.

**Mục Customize.** Đây là một mục của panel bên phải (`Customize`), được đọc ngoài luồng UI cho thư mục của session đang hiện (`AgentSetup`).

- Nó liệt kê các plugin, các MCP server kèm cách mỗi cái đã kết nối, và các skill, command và subagent, mỗi cái kèm việc nó của ai: của người dùng, của dự án hay của một plugin.
- Công tắc của một plugin bật hoặc tắt nó và dựng lại agent.
- Bấm vào một phần sẽ mở tệp của nó.
- Hai nút có chữ nằm đầu phần thân, chia đều bề rộng (`Customize.actions`): **Add…**, menu của nó (`Menus.AddToAgent`) thêm một MCP Server, một Skill, một Command, một Subagent, hoặc Plugins and Marketplaces, mỗi mục mở một form (`Customize.Form`, một `Harness.Dialog`); và **Reload**, đọc lại cả mục. Header của mục không còn nút nào.
- Nhóm Marketplaces liệt kê từng marketplace kèm số plugin nó liệt kê và số plugin đã cài. Bấm vào một marketplace sẽ liệt kê các plugin của nó để cài.

**Gỡ và cập nhật.** Mỗi hàng có một menu (`Menus.AgentRow` của một `Customize.Row`), khi bấm chuột phải và, với plugin và marketplace, sau một nút ⋯.

- Một plugin được bật hoặc tắt, hoặc được gỡ cài: thư mục của nó và những gì nó đã lưu bị xoá.
- Một marketplace liệt kê các plugin của nó (Browse Plugins…), được tải lại (Update), hoặc bị gỡ. Các plugin đã cài từ nó vẫn ở lại.
- Một server của người dùng được lấy ra khỏi `~/.lotuspad/mcp.json` bằng `McpServers.remove`, giữ nguyên các member khác của tệp.
- Một skill, command hoặc subagent của người dùng hay của dự án được mở, được hiện trong trình quản lý tệp, hoặc được chuyển vào Thùng rác, nơi có thể khôi phục. Một skill đi cùng thư mục của nó khi tệp của nó là `SKILL.md` của một thư mục nằm dưới `skills` (`Customize.trashed`); mọi thứ khác đi một mình.
- Những gì đi kèm một plugin không bao giờ bị gỡ riêng (`Customize.removable`). Mục menu của nó vẫn bị tắt và nói rõ điều đó.
- Mọi lần gỡ đều hỏi trước (`Customize.Removing`, một `Harness.Dialog`). Hộp thoại nói cái gì mất đi, cái gì ở lại, và có thể lấy lại được không. Một lỗi được hiện trong hộp thoại.

**Thêm.**

- **Một MCP server.** Đó là một tên và một dòng: một command (các từ tách bằng khoảng trắng, dấu nháy giữ một từ nguyên vẹn, các từ `NAME=value` đứng đầu đi vào environment của nó) hoặc một địa chỉ `http(s)`. Địa chỉ có path kết thúc bằng `/sse` là SSE, mọi địa chỉ khác là HTTP (`NewParts.server`).
  - Server được ghi vào `~/.lotuspad/mcp.json` bằng `McpServers.put`, giữ nguyên các member khác của tệp.
  - Một tên đã có ở đó thì bị từ chối.
  - Một tệp không đọc được thì không bao giờ bị ghi đè.
  - Tệp được ghi bên cạnh chính nó rồi chuyển vào chỗ.
  - `Json.render` ghi tệp. Luật: đọc lại những gì nó đã ghi thì trả lại value.
- **Một skill, command hoặc subagent.** Đó là một tên, một mô tả một dòng, và việc nó của ai: You (`~/.lotuspad`) hay This project (`.claude` trong thư mục).
  - `NewParts.file` đặt nó vào chỗ, và `NewParts.text` ghi đoạn text đầu tiên của nó với front matter mà agent đọc.
  - Một tệp đã có thì không bao giờ bị thay.
  - Tệp mới được mở trong editor.
- **Plugin.** Form nhận `owner/repo`, một địa chỉ git hoặc một thư mục.
  - Một marketplace vẫn mở trong form với các plugin của nó được liệt kê. Mỗi plugin ghi Installed, Not supported, hoặc có nút Install.
- **Sau mỗi thay đổi,** agent nạp lại những gì nó dùng và mục này được đọc lại.

**Các luật.**

- `NewPartsLawsTest`:
  - một dòng lệnh có các từ được đặt trong dấu nháy đọc lại thành chương trình, đối số và biến của nó;
  - một địa chỉ đọc ra là HTTP hoặc SSE;
  - một phần mới đọc lại được bằng bộ đọc của chính agent với tên và mô tả của nó;
  - tệp của một phần nằm trong thư mục của nó.
- `McpServersLawsTest`: một server được put vào tệp thì đọc lại được và phần còn lại giữ nguyên; một tệp không đọc được thì không bao giờ bị ghi đè.
- `JsonLawsTest`: các value và object đã render đọc lại được.
- `PluginsLawsTest` và `PluginIndexLawsTest` bao phủ các manifest và index.

## Hệ quả

- Plugin viết cho các agent khác cài vào đây không cần sửa, trong chừng mực Lotuspad dùng các phần của chúng. Hook và language server trong một plugin được liệt kê là không dùng, không bao giờ chạy.
- MCP server của riêng người dùng nằm trong một tệp mà các công cụ khác có thể sửa. Lotuspad chỉ đổi member mà nó thêm.
- Server và các phần của riêng một plugin chỉ bị gỡ cùng với plugin.
