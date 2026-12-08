# 103. Sandbox cho lệnh của agent riêng

> Bản đọc tiếng Việt của [0103-command-sandbox.md](0103-command-sandbox.md). Sửa bản này thì sửa bản kia trong cùng commit.

- **Ngày:** 2026-12-08
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Agent riêng của Lotuspad chạy `execute` và lệnh nền dưới tên người dùng, với toàn quyền của người dùng, ở mọi chế độ. Ở Auto, không có gì đứng giữa một sai sót của model (hay một prompt bị cài vào file nó đọc) với file và khóa của người dùng. Lệnh đã được duyệt ở chế độ Ask hay Edits cũng không bị giới hạn. Backend Codex vốn đã chạy trong sandbox của Codex; agent riêng thì chưa.

## Quyết định

**Sandbox của hệ điều hành, bật sẵn ở mọi chế độ.** `lotus.agent.Sandbox` là hàm thuần: một `Policy` (thư mục được ghi, đường dẫn chỉ đọc nằm trong đó, đường dẫn bị giấu, mạng bật hay tắt) và các tham số để chạy một lệnh dưới policy đó.

- **macOS: Seatbelt.** `/usr/bin/sandbox-exec -p <profile>`. Profile gồm:
  1. `(allow default)`;
  2. `(deny file-write*)`;
  3. một luật `(allow file-write* …)` cho `/dev` và các thư mục được ghi;
  4. một luật `(deny file-write* …)` cho các đường dẫn chỉ đọc, mỗi cái là một `subpath` hay một `literal`;
  5. một luật `(deny file-write-unlink …)` với một `literal` cho mỗi thư mục được ghi, nên chính mục của nó không thể bị xóa hay đổi tên: `rm -rf ~/.npm && ln -s ~/.zshrc ~/.npm` thất bại ngay ở `rm`, còn file bên trong vẫn được tạo và xóa như trước;
  6. `(deny file-read* file-write* …)` cho mỗi thư mục (`subpath`) hay file (`literal`) bị giấu;
  7. khi tắt mạng, thêm `(deny network-outbound (remote ip))` và `(deny network-inbound (local ip))`. Socket cục bộ vẫn mở, nên DNS qua bộ phân giải của hệ thống vẫn chạy.

  Luật viết sau thắng, nên một bí mật nằm trong thư mục được ghi vẫn bị giấu.
- **Linux: bubblewrap.** `bwrap --ro-bind / / --dev /dev --unshare-pid --proc /proc --die-with-parent`, rồi:
  - `--bind p p` cho mỗi thư mục được ghi (một mount point, không thể bị xóa hay đổi tên);
  - `--ro-bind p p` phủ lên mỗi đường dẫn chỉ đọc đang tồn tại;
  - `--tmpfs` phủ lên mỗi thư mục bị giấu, `--ro-bind /dev/null` phủ lên mỗi file bị giấu;
  - `--unshare-net` khi tắt mạng;
  - `--` và lệnh.
- **Lệnh được làm gì.**
  - **Đọc** ở mọi nơi, trừ bí mật của người dùng (`Sandbox.secrets`): `~/.ssh`, `~/.aws`, `~/.gnupg`, `~/Library/Keychains`, `~/.local/share/keyrings`, `~/.password-store`, `~/.config/gcloud`, `~/.azure`, `~/.netrc`, `~/.git-credentials`, cùng `secrets.json` và `agent.properties` (API key) của Lotuspad.
  - **Ghi** trong thư mục dự án, thư mục `.git` nơi repository giữ các nhánh (`git rev-parse --git-common-dir`, để worktree commit được), `/tmp`, `/var/tmp`, thư mục tạm của Java và của `$TMPDIR`, và trên macOS là thư mục cha của nó (chứa cache `C` cạnh `T`).
  - **Ghi** cả trong cache của các công cụ build và quản lý gói (`Sandbox.caches`, một danh sách thuần theo từng nền tảng): `~/.m2`, `~/.gradle`, `~/.sbt`, `~/.ivy2/cache`, `~/.npm`, `~/.pnpm-store`, `~/.local/share/pnpm`, `~/.yarn`, `~/.bun/install/cache`, `~/.cargo/registry`, `~/.cargo/git`, các file khóa và chỉ mục của Cargo (`~/.cargo/.package-cache`, `.package-cache-mutate`, `.global-cache`), `~/go/pkg` và `~/.cache` (pip, uv, cache build của Go, node-gyp trên Linux); trên macOS thêm `~/Library/Caches` (cache build của Go, pip, Yarn, node-gyp ở đó) và `~/Library/pnpm`. Toolchain (`~/.rustup`, `~/.sdkman`, `~/.cargo/bin`) chỉ được đọc: build cần đọc chúng, không cần ghi.
  - **Ghi** cả trong các thư mục người dùng thêm ở Settings › Agent › Safety › "Writable folders" (cách nhau bằng dấu phẩy, `~/` là thư mục home; `AgentOptions.sandbox`, một `Sandbox.Options`).
  - **Không ghi** những gì Lotuspad hay git sẽ chạy ngoài sandbox (`Sandbox.guarded`, giữ chỉ đọc):
    - thư mục `.lotuspad` của dự án (hook, máy chủ MCP, language server, công tắc) và các file dự án của `ProjectSettings.TRUSTED` (`.claude/settings.json`, `.claude/settings.local.json`, `.mcp.json`);
    - `config` và `config.worktree` của repository, thư mục `hooks` của nó và thư mục mà `core.hooksPath` chỉ tới (`git rev-parse --git-path hooks`; `.husky` ở dự án dùng nó), và với worktree thì `commondir`, `gitdir`, `config.worktree` của nó và file `.git` của dự án;
    - khi không có repository, thư mục `.git` của dự án, để không ai tạo ra được nó.

    Object, ref, index và log vẫn ghi được, nên `git add` và `git commit` chạy được trong sandbox. Lệnh ghi config của git (`git config`, một nhánh theo dõi remote) bị từ chối và cần `execute_outside_sandbox`.
  - **Quyết định một lần cho mỗi agent.** Policy được đọc từ đĩa và git ở lệnh đầu tiên của agent rồi giữ suốt đời nó, nên không lệnh nào dời được chỗ mà lệnh sau được ghi. Đường dẫn lấy theo đường thật (`/private/tmp`), vì Seatbelt so sánh theo đường thật. Dự án và thư mục của repository được giữ khi chúng là thư mục và bản thân không phải link (thư mục bên trên chúng có thể là link: dự án mở qua một link). Một cache hay thư mục người dùng thêm chỉ được giữ khi đường thật của nó chính là đường dẫn đó và là một thư mục (`Sandbox.settled`): cái nào là link, hoặc nằm dưới một link, đều bị bỏ ra, nên `~/.npm` bị một lệnh trước đó thay bằng link cũng không ghi được ở agent kế tiếp. Trên macOS, cache chưa tồn tại được cho phép theo đường dẫn của nó, vì Seatbelt kiểm đường thật của từng lần ghi; bubblewrap chỉ bind những gì đang có.
  - **Không thư mục thêm nào mở ra một bí mật.** `Sandbox.allowed` bỏ mọi cache hay thư mục thêm vào mà chính nó là bí mật, nằm trong một bí mật, hoặc chứa một bí mật (`~`, `~/Library`, `~/.config`), dù người dùng viết gì; các bí mật cũng bị giấu sau mọi luật ghi. Trên macOS, bí mật chưa tồn tại cũng bị giấu, nên không tạo ra được; bubblewrap chỉ giấu được cái đang có, và luật "không thư mục thêm nào chứa bí mật" giữ cho bí mật chưa có không bị tạo ra ở đó.
  - **Mạng** bật, trừ khi tắt mục Settings › Agent › Safety › "Network in the sandbox".
- **Ở đâu.** `scope.Sandboxes` là engine. Nó tìm sandbox của máy một lần cho mỗi tiến trình bằng cách chạy thử (một profile tầm thường, hoặc `bwrap … true`), rồi quyết định policy một lần cho mỗi agent. `ProjectTools.execute` và `BackgroundTools.start_background` chạy `Shell.of(command)` qua nó. Hook (ADR 0102) và lệnh `afterEdit` là của chính người dùng nên chạy ngoài sandbox, như hook của Claude Code.
- **Công tắc.** Settings › Agent › Safety › "Sandbox commands", bật sẵn, ở mọi chế độ kể cả Auto (`AgentOptions.sandbox`: bật hay tắt, mạng và các thư mục thêm; đổi thì agent được tạo lại, nên có hiệu lực từ lệnh kế tiếp).

**Ra khỏi sandbox chỉ khi người dùng đồng ý.** Một công cụ mới, `execute_outside_sandbox(command, reason, timeout)`, chạy lệnh với toàn quyền của người dùng.

- Nó mang một luật ask của AgentScope, luật này đứng trước chế độ trong thứ tự xét quyền của AgentScope. Vì thế nó luôn được hỏi ở mọi chế độ, kể cả Auto.
- Không luật nào cho phép nó (`Permissions.allowed` luôn false với nó, kể cả `tool:*` và `*`) và thẻ của nó không có nút "Always allow" (`Permissions.ruleFor` rỗng), nên `Agents.unasked` không bao giờ để các lệnh người dùng đã cho phép trả lời thay cho nó.
- Subagent cũng có cùng luật đó.
- Thẻ duyệt hiện lệnh và lý do.
- Khi một lệnh trong sandbox thất bại và output trông như bị từ chối (`Sandbox.refused`: "Operation not permitted", "Read-only file system", tên host không phân giải được…), kết quả của nó nói rằng có thể sandbox đã chặn và nêu tên công cụ này. Model xin phép, người dùng quyết định.
- Với hook, nó là `Bash` với `dangerouslyDisableSandbox: true`, đúng trường của Claude Code. Hook có thể từ chối hay hỏi về nó, nhưng "allow" của hook coi như không trả lời (`Agents.decision`): thẻ vẫn hiện, ở mọi chế độ.

**Git của chính Lotuspad không bao giờ chạy thứ repository chỉ tới.** `GitCli` bắt đầu mọi lệnh bằng `-c core.fsmonitor=false`, nên lệnh status đọc ở mỗi thay đổi trên đĩa không chạy chương trình monitor nào, dù config của repository viết gì. Commit, push và đổi nhánh từ panel Git chạy hook của repository như git chạy chúng, đúng như người dùng mong ở `pre-commit` hay `.husky` của chính họ: sandbox không ghi được các hook đó và không chỉ `core.hooksPath` sang nơi khác được, nên thứ chạy là thứ người dùng đã đặt ở đó.

**Không có sandbox: nói một lần, chạy như cũ.** Trên Windows, hoặc trên Linux không có `bwrap` chạy được (chưa cài, hoặc user namespace bị tắt), lệnh chạy như trước. Khi công tắc đang bật, session được báo một lần kèm lý do (`AgentEvent.Note` ở yêu cầu đầu tiên của session).

**Luật** (`SandboxLawsTest` và `PermissionsLawsTest`, jqwik):

- không luật nào cho phép `execute_outside_sandbox`, và không luật nào được đề xuất cho nó;
- lệnh chạy đúng như đã cho, sau các tham số của sandbox;
- bubblewrap bind mọi thư mục được ghi và giấu mọi bí mật sau các lệnh bind;
- Seatbelt chỉ cho ghi trong một luật nêu các thư mục được ghi, và giấu mọi bí mật sau luật đó;
- luật mạng có mặt đúng khi tắt mạng;
- `NONE` để nguyên lệnh;
- không thư mục người dùng thêm nào, và không cache nào, được ghi khi nó là, nằm trong hoặc chứa một bí mật, còn mọi thư mục khác được giữ; profile Seatbelt giấu mọi bí mật sau các thư mục nó cho ghi (với mọi danh sách quanh các bí mật: từng bí mật, các thư mục cha của nó, `~`, những gì nằm bên trong);
- các cache không chứa bí mật nào và đều nằm dưới thư mục home;
- Seatbelt cấm ghi vào mọi đường dẫn chỉ đọc sau luật cho phép, và cấm xóa mục của chính từng thư mục được ghi; bubblewrap bind mọi đường dẫn chỉ đọc ở chế độ chỉ đọc sau các bind được ghi;
- `settled` không bao giờ giữ một thư mục có đường thật ở nơi khác, và giữ thư mục có đường thật chính là nó;
- `guarded` gồm `.lotuspad` của dự án, các file của `ProjectSettings.TRUSTED`, config và hook của repository và thư mục `core.hooksPath`, không bao giờ gồm chính thư mục dự án hay repository, và chỉ gồm đường dẫn nằm trong chúng; khi không có repository thì là `.git` của dự án.

`SandboxTest` chạy lệnh thật trong sandbox ở nơi có công cụ, nơi khác thì bỏ qua:

- `touch` trong thư mục home thất bại;
- `touch` trong dự án chạy được;
- không liệt kê được `~/.ssh`;
- Auto vẫn hỏi trước `execute_outside_sandbox`, và sau khi đồng ý thì `touch` của nó chạy được;
- ghi được vào một cache và vào thư mục người dùng thêm, còn `~` do người dùng thêm vẫn đóng;
- `rm -rf <added folder> && ln -s <a folder in ~> <added folder>`, và tương tự với một file trong `~`, thất bại ở `rm`, và không có gì bị ghi ra ngoài;
- thư mục người dùng thêm mà là link tới một thư mục trong `~` thì không ghi được;
- trong một repository, `git config core.fsmonitor …`, ghi vào `.git/hooks/pre-commit`, vào `.lotuspad/hooks.json` và vào `.mcp.json` đều bị từ chối, còn `git add` và `git commit` chạy được.

`GitCliTest` đặt `core.fsmonitor` thành một lệnh để lại một file và kiểm rằng status, stage và commit không để lại file nào.

Đã kiểm tra trên macOS 27 qua chính `execute` của agent ở chế độ Auto, với profile Lotuspad tạo ra: `mvn -q compile` trên một dự án nhỏ phải tải `commons-text` về `~/.m2`, `mvn -q -o dependency:resolve`, `npm install` và `npm ci` trên một gói nhỏ khi bật mạng đều kết thúc với exit 0; `touch ~/x` và `ls ~/.ssh` bị từ chối. Với các thư mục của bản đầu của ADR này (chưa có cache), cũng lệnh `mvn -q compile` đó thất bại: `~/.m2/repository/…: Operation not permitted`.

Chưa làm:
- cache mà công cụ đặt ở chỗ khác (qua biến môi trường, hoặc công cụ ít gặp) cần người dùng thêm thư mục của nó trong Settings; cache được tạo sau lệnh đầu tiên của agent chỉ ghi được trên Linux từ agent kế tiếp;
- trên Linux, đường dẫn chỉ đọc chưa tồn tại thì không bind được, nên một lệnh có thể tạo ra nó: file dự án mà nó tạo ra khi đó được sổ tin cậy hỏi (ADR 0102) trước khi chạy bất cứ gì, còn `.git` mà nó tạo trong thư mục chưa có thì `GitCli` đọc mà không dùng monitor;
- Windows không có sandbox.
