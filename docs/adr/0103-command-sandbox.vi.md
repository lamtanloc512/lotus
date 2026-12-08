# 103. Sandbox cho lệnh của agent riêng

> Bản đọc tiếng Việt của [0103-command-sandbox.md](0103-command-sandbox.md). Sửa bản này thì sửa bản kia trong cùng commit.

- **Ngày:** 2026-12-08
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Agent riêng của Lotuspad chạy `execute` và lệnh nền dưới tên người dùng, với toàn quyền của người dùng, ở mọi chế độ. Ở Auto, không có gì đứng giữa một sai sót của model (hay một prompt bị cài vào file nó đọc) với file và khóa của người dùng. Lệnh đã được duyệt ở chế độ Ask hay Edits cũng không bị giới hạn. Backend Codex vốn đã chạy trong sandbox của Codex; agent riêng thì chưa.

## Quyết định

**Sandbox của hệ điều hành, bật sẵn ở mọi chế độ.** `lotus.agent.Sandbox` là hàm thuần: một `Policy` (thư mục được ghi, đường dẫn bị giấu, mạng bật hay tắt) và các tham số để chạy một lệnh dưới policy đó.

- **macOS: Seatbelt.** `/usr/bin/sandbox-exec -p <profile>`. Profile gồm:
  1. `(allow default)`;
  2. `(deny file-write*)`;
  3. một luật `(allow file-write* …)` cho `/dev` và các thư mục được ghi;
  4. `(deny file-read* file-write* …)` cho mỗi thư mục (`subpath`) hay file (`literal`) bị giấu;
  5. khi tắt mạng, thêm `(deny network-outbound (remote ip))` và `(deny network-inbound (local ip))`. Socket cục bộ vẫn mở, nên DNS qua bộ phân giải của hệ thống vẫn chạy.

  Luật viết sau thắng, nên một bí mật nằm trong thư mục được ghi vẫn bị giấu.
- **Linux: bubblewrap.** `bwrap --ro-bind / / --dev /dev --unshare-pid --proc /proc --die-with-parent`, rồi:
  - `--bind p p` cho mỗi thư mục được ghi;
  - `--tmpfs` phủ lên mỗi thư mục bị giấu, `--ro-bind /dev/null` phủ lên mỗi file bị giấu;
  - `--unshare-net` khi tắt mạng;
  - `--` và lệnh.
- **Lệnh được làm gì.**
  - **Đọc** ở mọi nơi, trừ bí mật của người dùng (`Sandbox.secrets`): `~/.ssh`, `~/.aws`, `~/.gnupg`, `~/Library/Keychains`, `~/.local/share/keyrings`, `~/.password-store`, `~/.config/gcloud`, `~/.azure`, `~/.netrc`, `~/.git-credentials`, cùng `secrets.json` và `agent.properties` (API key) của Lotuspad.
  - **Ghi** trong thư mục dự án, thư mục `.git` nơi repository giữ các nhánh (`SandboxWrites.gitDir`, để worktree commit được), `/tmp`, `/var/tmp`, thư mục tạm của Java và của `$TMPDIR`, và trên macOS là thư mục cha của nó (chứa cache `C` cạnh `T`).
  - **Ghi** cả trong cache của các công cụ build và quản lý gói (`Sandbox.caches`, một danh sách thuần theo từng nền tảng): `~/.m2`, `~/.gradle`, `~/.sbt`, `~/.ivy2/cache`, `~/.npm`, `~/.pnpm-store`, `~/.local/share/pnpm`, `~/.yarn`, `~/.bun/install/cache`, `~/.cargo/registry`, `~/.cargo/git`, các file khóa và chỉ mục của Cargo (`~/.cargo/.package-cache`, `.package-cache-mutate`, `.global-cache`), `~/go/pkg` và `~/.cache` (pip, uv, cache build của Go, node-gyp trên Linux); trên macOS thêm `~/Library/Caches` (cache build của Go, pip, Yarn, node-gyp ở đó) và `~/Library/pnpm`. Toolchain (`~/.rustup`, `~/.sdkman`, `~/.cargo/bin`) chỉ được đọc: build cần đọc chúng, không cần ghi.
  - **Ghi** cả trong các thư mục người dùng thêm ở Settings › Agent › Safety › "Writable folders" (cách nhau bằng dấu phẩy, `~/` là thư mục home; `AgentOptions.sandbox`, một `Sandbox.Options`).
  - Đường dẫn lấy theo đường thật (`/private/tmp`), vì Seatbelt so sánh theo đường thật, và chỉ lấy những cái đang tồn tại.
  - **Không thư mục thêm nào mở ra một bí mật.** `Sandbox.allowed` bỏ mọi cache hay thư mục thêm vào mà chính nó là bí mật, nằm trong một bí mật, hoặc chứa một bí mật (`~`, `~/Library`, `~/.config`), dù người dùng viết gì; các bí mật cũng bị giấu sau mọi luật ghi. Trên macOS, bí mật chưa tồn tại cũng bị giấu, nên không tạo ra được; bubblewrap chỉ giấu được cái đang có, và luật "không thư mục thêm nào chứa bí mật" giữ cho bí mật chưa có không bị tạo ra ở đó.
  - **Mạng** bật, trừ khi tắt mục Settings › Agent › Safety › "Network in the sandbox".
- **Ở đâu.** `scope.Sandboxes` là engine. Nó tìm sandbox của máy một lần cho mỗi tiến trình bằng cách chạy thử (một profile tầm thường, hoặc `bwrap … true`), rồi đọc policy từ đĩa ở mỗi lệnh. `ProjectTools.execute` và `BackgroundTools.start_background` chạy `Shell.of(command)` qua nó. Hook (ADR 0102) và lệnh `afterEdit` là của chính người dùng nên chạy ngoài sandbox, như hook của Claude Code.
- **Công tắc.** Settings › Agent › Safety › "Sandbox commands", bật sẵn, ở mọi chế độ kể cả Auto (`AgentOptions.sandbox`: bật hay tắt, mạng và các thư mục thêm, đọc ở mỗi lệnh, nên thay đổi có hiệu lực từ lệnh kế tiếp).

**Ra khỏi sandbox chỉ khi người dùng đồng ý.** Một công cụ mới, `execute_outside_sandbox(command, reason, timeout)`, chạy lệnh với toàn quyền của người dùng.

- Nó mang một luật ask của AgentScope, luật này đứng trước chế độ trong thứ tự xét quyền của AgentScope. Vì thế nó luôn được hỏi ở mọi chế độ, kể cả Auto.
- Không luật nào cho phép nó (`Permissions.allowed` luôn false với nó, kể cả `tool:*` và `*`) và thẻ của nó không có nút "Always allow" (`Permissions.ruleFor` rỗng), nên `Agents.unasked` không bao giờ để các lệnh người dùng đã cho phép trả lời thay cho nó.
- Subagent cũng có cùng luật đó.
- Thẻ duyệt hiện lệnh và lý do.
- Khi một lệnh trong sandbox thất bại và output trông như bị từ chối (`Sandbox.refused`: "Operation not permitted", "Read-only file system", tên host không phân giải được…), kết quả của nó nói rằng có thể sandbox đã chặn và nêu tên công cụ này. Model xin phép, người dùng quyết định.
- Với hook, nó là `Bash` với `dangerouslyDisableSandbox: true`, đúng trường của Claude Code.

**Không có sandbox: nói một lần, chạy như cũ.** Trên Windows, hoặc trên Linux không có `bwrap` chạy được (chưa cài, hoặc user namespace bị tắt), lệnh chạy như trước. Khi công tắc đang bật, session được báo một lần kèm lý do (`AgentEvent.Note` ở yêu cầu đầu tiên của session).

**Luật** (`SandboxLawsTest` và `PermissionsLawsTest`, jqwik):

- không luật nào cho phép `execute_outside_sandbox`, và không luật nào được đề xuất cho nó;
- lệnh chạy đúng như đã cho, sau các tham số của sandbox;
- bubblewrap bind mọi thư mục được ghi và giấu mọi bí mật sau các lệnh bind;
- Seatbelt chỉ cho ghi trong một luật nêu các thư mục được ghi, và giấu mọi bí mật sau luật đó;
- luật mạng có mặt đúng khi tắt mạng;
- `NONE` để nguyên lệnh;
- không thư mục người dùng thêm nào, và không cache nào, được ghi khi nó là, nằm trong hoặc chứa một bí mật, còn mọi thư mục khác được giữ; profile Seatbelt giấu mọi bí mật sau các thư mục nó cho ghi (với mọi danh sách quanh các bí mật: từng bí mật, các thư mục cha của nó, `~`, những gì nằm bên trong);
- các cache không chứa bí mật nào và đều nằm dưới thư mục home.

`SandboxTest` chạy lệnh thật trong sandbox ở nơi có công cụ, nơi khác thì bỏ qua:

- `touch` trong thư mục home thất bại;
- `touch` trong dự án chạy được;
- không liệt kê được `~/.ssh`;
- Auto vẫn hỏi trước `execute_outside_sandbox`, và sau khi đồng ý thì `touch` của nó chạy được;
- ghi được vào một cache và vào thư mục người dùng thêm, còn `~` do người dùng thêm vẫn đóng.

Đã kiểm tra trên macOS 27 qua chính `execute` của agent ở chế độ Auto, với profile Lotuspad tạo ra: `mvn -q compile` trên một dự án nhỏ phải tải `commons-text` về `~/.m2`, `mvn -q -o dependency:resolve`, `npm install` và `npm ci` trên một gói nhỏ khi bật mạng đều kết thúc với exit 0; `touch ~/x` và `ls ~/.ssh` bị từ chối. Với các thư mục của bản đầu của ADR này (chưa có cache), cũng lệnh `mvn -q compile` đó thất bại: `~/.m2/repository/…: Operation not permitted`.

Chưa làm: cache mà công cụ đặt ở chỗ khác (qua biến môi trường, hoặc công cụ ít gặp) cần người dùng thêm thư mục của nó trong Settings; Windows không có sandbox.
