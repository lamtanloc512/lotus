# 96. Skill, command hoặc subagent do agent soạn

> Bản tiếng Anh dành cho agent: [0096-drafted-parts.md](0096-drafted-parts.md). Sửa bản này thì sửa bản kia trong cùng commit.

- **Ngày:** 2026-12-08
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Menu + của composer có New Skill, New Command và New Subagent. Mỗi mục mở `Customize.Form`, nhận một tên và một dòng mô tả, ghi file giữ chỗ bằng `NewParts.text` rồi mở để người dùng tự viết. Viết cho tốt thì phải biết định dạng: các khóa frontmatter, một description nói khi nào dùng, `$ARGUMENTS` trong command, tools và model của subagent.

## Quyết định

1. Form có thêm một đường bên cạnh Create: ô nhiều dòng "What should it do?" (`Form.wish`, `Customize.Wish`) và nút "Draft with the agent" (`Customize.Draft`, hoặc ⌘↩ trong ô). Nút này thành nút chính khi ô có chữ; Create giữ nguyên như cũ và không mở session nào.
2. Soạn bằng agent kiểm tra những gì Create kiểm tra, cộng thêm ô mô tả không được trống, rồi tạo file y như Create (cùng chỗ, cùng nội dung giữ chỗ, của người dùng hay của project). Command tạo file trả về `Customize.Drafted(made, title, prompt)`: form đóng và file mở trong editor như sau Create, rồi một session mới mở trong tab riêng với `prompt` là yêu cầu đầu tiên, tên "Draft skill tên" (hoặc command, subagent), làm việc trong thư mục nơi form được mở.
3. Prompt là một hàm thuần, `NewParts.prompt(kind, name, file, wish)`: chỉ viết đúng một file đó (đường dẫn tuyệt đối), không đổi gì khác, không hỏi lại; nguyên văn lời người dùng; quy tắc định dạng của loại đó (`name` của `SKILL.md` và một `description` nói khi nào dùng skill; `description` và `argument-hint` tùy chọn của command cùng phần thân có `$ARGUMENTS`; `name`, `description`, `tools`, `model` của subagent và system prompt của nó).
4. Một hàm duy nhất mở session kèm yêu cầu đầu tiên, `Harness.start(m, title, root, request, env)`: một session mới có tên (`State.fresh(mode, title)`, cũng được `Crews.spawn` dùng, ADR 0087), gắn thư mục, rồi `Harness.send`. Nó chạy ở chế độ mặc định của người dùng, nên mọi chỉnh sửa vẫn xin duyệt như mọi session, trên provider và model mà session mới dùng, tức cái người dùng chọn gần nhất (`Harness.configure`).
5. Session mới được hiện ra: editor giữ file và, ở view Editor, cuộc hội thoại nằm ở panel bên phải cạnh nó, để người dùng xem file được điền dần và trả lời các yêu cầu duyệt.

## Luật

`NewPartsLawsTest`: prompt soạn thảo nêu đúng file, giữ nguyên văn lời người dùng và dặn chỉ đổi đúng một file đó; nó đưa quy tắc của loại mình (`name` và `description` của skill, `$ARGUMENTS` của command, `tools` và `model` của subagent) và không đưa quy tắc của loại khác. `CustomizeTest` chạy cả hai đường không cửa sổ: Draft ghi file giữ chỗ, mở nó, và mở đúng một session mới trong thư mục project, ở chế độ mặc định, với yêu cầu là prompt; Draft khi chưa mô tả thì báo lý do và không ghi gì; Create không mở session nào.

## Chưa làm

Phần tạo cho người dùng (`~/.lotuspad`) nằm ngoài thư mục của session; backend nào giữ việc ghi trong thư mục sẽ hỏi, hoặc từ chối, như với mọi file như vậy.
