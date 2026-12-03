# Git trong Lotuspad

> Bản tiếng Anh cho agent: [git.md](git.md).

Task 4.1 của kế hoạch Lotuspad: Lotuspad nói chuyện với git bằng cách nào, và các kiểu dữ liệu mà các task
git dựa vào. Tháng 12 năm 2026.

## Quyết định

Lotuspad chạy **git dòng lệnh** đã cài trên máy và đọc các định dạng dành cho máy của nó
(`status --porcelain=v2 -z`, `for-each-ref` với các trường ngăn bằng NUL, `worktree list --porcelain -z`,
unified diff, `blame --porcelain`). Lotuspad không nhúng JGit.

Các parser và mọi giá trị đều thuần, nằm trong một module mới `lotus-git` (JPMS module `lotus.git`, chỉ
requires `java.base`). Các hiệu ứng nằm sau một interface, `GitPort`, được gọi từ command giống
`LanguagePort` và `AgentPort`.

## Bằng chứng

Đo trên máy này (macOS, arm64, JDK 25.0.5.1) ngày 2026-12-02. JGit là bản 7.8.1.202611041320-r, bản mới
nhất trên Maven Central, chạy bằng một probe nháp bên ngoài repository.

| Câu hỏi | git dòng lệnh | JGit 7.8.1 |
|---|---|---|
| Dung lượng thêm vào `Lotuspad.app` | 0 byte | 4,1 MB (`org.eclipse.jgit` 3,45 MB, commons-codec 0,42 MB, JavaEWAH 0,17 MB, slf4j-api 0,07 MB). SSH cho fetch và push thêm `org.eclipse.jgit.ssh.apache` 0,30 MB và `sshd-osgi` 1,92 MB, thành 6,3 MB |
| JPMS | không phải dependency | `Automatic-Module-Name: org.eclipse.jgit`, không có `module-info`. Điều đó không chặn gì: `lotus-pad` và `lotus-agent` không có `module-info` và chạy trên class path. Nhưng `lotus.git` sẽ không còn chỉ requires `java.base` |
| Worktree | `git worktree add`, `list`, `remove`, `lock` | Mở được một linked worktree: probe đọc được nhánh và status của worktree này qua `.git/worktrees/git-port` và `commondir`. Không có lệnh nào để thêm, liệt kê hay xoá worktree (không có `WorktreeCommand` trong các lớp `*Command` của `org.eclipse.jgit.api`). Task 4.10 cần đúng những lệnh đó |
| Status, 50.055 file được theo dõi và 20.910 file chưa theo dõi (`~/Tools/unstopable`) | 0,28 s mỗi lần, mỗi lần một tiến trình mới (`-uall`, 3 lần) | 1,64 s ở lần gọi đầu trong một JVM mới, sau đó 0,46 đến 0,51 s |
| Status, worktree này | trung vị 23 ms qua 10 lần | 3,07 s ở lần gọi đầu, sau đó 13 đến 15 ms |
| Chi phí một lần gọi | trung vị 9 ms với git 2.55 của Homebrew, 14 đến 18 ms qua `/usr/bin/git` của Apple (`rev-parse HEAD`, 10 lần). `show`, `blame` và `diff` một file: 20 đến 24 ms | không có |
| Tính năng cho repository lớn | `core.fsmonitor`, `core.untrackedCache`, sparse checkout, đúng như người dùng đã cấu hình | trong jar không có chuỗi `fsmonitor` hay `untrackedCache`: mỗi lần nó duyệt cả cây |
| Thông tin đăng nhập cho fetch và push | helper và agent của chính người dùng: ở đây là `osxkeychain` và Git Credential Manager, cùng `ssh-agent` | không hỗ trợ `credential.helper` (chuỗi này không có trong jar). Chỉ có `.netrc` và provider ta tự viết; SSH qua Apache MINA, tự quản khoá riêng |
| Không cài git | các tính năng git tắt; xem bên dưới | mọi thứ vẫn chạy |
| Thấy giống terminal của người dùng và của agent | có: cùng config, hook, filter, LFS, ký commit | mỗi thứ là cài đặt riêng của JGit, nếu nó có |

Các sự thật về định dạng lấy từ release notes của git (`RelNotes` đi kèm git của Homebrew): status
porcelain v2 có từ 2.11, `--no-optional-locks` từ 2.15, `worktree list -z` từ 2.36. Vậy Lotuspad cần
**git 2.36 trở lên**. Git của Apple trên máy này là 2.54 (Apple Git-157).

JGit chỉ thắng khi máy không có git. Trường hợp đó có thật trên một máy Mac mới, nhưng cách sửa (cài
command line tools) chỉ là một hộp thoại, và mọi coding agent mà Lotuspad chạy đều dùng git dòng lệnh. JGit
thua ở những thứ task 4.10 và fetch, push sau này cần (worktree, thông tin đăng nhập của người dùng), ở tốc
độ trên repository lớn, và ở 4 đến 6 MB.

Không theo đuổi: libgit2 qua Foreign Function API. Nó cần một thư viện native cho mỗi nền tảng và, giống
JGit, không chạy credential helper hay hook của người dùng. Không điều gì ở trên nghiêng về nó hơn dòng lệnh.

## Mã nằm ở đâu

`lotus-git`, một module mới, vì cả hai bên gọi đều cần nó. `lotus-pad` sẽ dùng nó cho mọi task git, còn
`lotus-agent` đã chạy git rồi (`Codex.committed`, `git show HEAD:path`). Đặt `Git` trong `lotus-pad` thì lời
gọi đó không chuyển sang được, vì `lotus-pad` phụ thuộc `lotus-agent` chứ không ngược lại.

Module không có dependency nào. Bộ test của nó chứa các luật và một spike (bên dưới). Chưa ai phụ thuộc vào
nó; task 4.2 thêm nó vào `lotus-pad` và `lotus-agent`.

## Các kiểu

Mọi giá trị là record hoặc enum, bất biến, được kiểm tra trong constructor. Đường dẫn là tương đối so với
gốc working tree, ngăn bằng `/`, đúng như git in ra với `-z` (không bao giờ có ngoặc kép).

### `Git` (thuần)

| Kiểu | Là gì |
|---|---|
| `Status(Head head, List<Entry> entries)` | trạng thái working tree, từ `git status --porcelain=v2 -z --branch` |
| `Head(oid, branch, upstream, ahead, behind)` | `""` khi chưa có commit, khi detached, khi không có upstream; ahead và behind bằng 0 nếu không có upstream |
| `Entry`, sealed: `Changed(path, index, worktree)`, `Renamed(path, from, index, worktree)`, `Unmerged(path, conflict)`, `Untracked(path)`, `Ignored(path)` | mỗi loại dòng porcelain một record (`1`, `2`, `u`, `?`, `!`). `staged()` và `unstaged()` cho biết nó vào danh sách nào của panel commit |
| `Change` (`.MTADRC`), `Conflict` (`DD AU UD UA DU AA UU`) | các chữ cái trạng thái, nên không dựng được một cặp vô lý |
| `Tint` và `tints(Status)` | màu của panel thư mục cho từng đường dẫn, và cho mỗi thư mục là màu khẩn nhất bên dưới nó |
| `Branch(ref, oid, current, upstream, ahead, behind, gone)` | từ `for-each-ref`; `name()` và `remote()` |
| `Worktree(path, oid, branch, bare, locked)` | từ `worktree list --porcelain -z`; thay cho `Projects.Worktree` và `Projects.parse` |
| `Rev`, sealed: `Index`, `Ref(name)`, với `Rev.HEAD` và `Rev.INDEX` | đọc phiên bản nào của một file |
| `Compare` (`UNSTAGED`, `STAGED`, `HEAD`) | một diff so hai phiên bản nào |
| `Commit(oid, author, email, time, summary)` | commit của một dòng trong blame; `uncommitted()` cho id toàn số 0 |
| `Remote(name, url)`, `origin(remotes)` | một remote và địa chỉ nó fetch, từ `git remote -v`; `origin` là remote tên `origin`, nếu không thì remote đầu tiên |
| `Git.Args` | đúng các tham số mà mỗi parser đọc output của nó (`STATUS`, `BRANCHES`, `WORKTREES`, `REMOTES`, `show`, `diff`, `blame`, `history`), để một định dạng và parser của nó đổi cùng một chỗ |
| `Permalink` | liên kết tới các dòng của một file trên trang web của repository, dựng từ địa chỉ remote, commit, đường dẫn và các dòng; xem bên dưới |

Các hàm: `status`, `branches`, `worktrees` và `blame` đọc output của git và ném `IllegalArgumentException`
nêu tên bản ghi không đọc được. `render`, `renderBranches`, `renderWorktrees` và `renderBlame` in lại đúng
các định dạng đó, cho các luật và cho một port giả lập trong test.

`Git.history` đọc `git log -z --max-count=100 --format=%H%x00%an%x00%ae%x00%at%x00%s -- path`: năm trường
cách nhau bằng NUL cho mỗi commit, và sau mỗi commit cũng có một NUL, nên output là `5n + 1` trường với trường
cuối rỗng. Commit là chính `Commit` mà blame dùng (giờ tác giả). `Git.HISTORY_LIMIT` (100) là giới hạn; file chỉ
được theo bằng tên, nên lịch sử trước khi đổi tên không có trong đó. `Git.remotes` đọc các dòng `(fetch)` của
`git remote -v`, in địa chỉ đã áp dụng `url.*.insteadOf`.

### `Permalink` (thuần)

`Permalink.of(remote, commit, path, first, last)` trả về liên kết hoặc không gì cả; `Permalink.host(remote)` nói
địa chỉ thuộc trang nào, để nơi gọi giải thích vì sao không có liên kết. Địa chỉ được đọc ở các dạng git nhận
(`https`, `http`, `ssh`, `git`, và dạng ngắn `user@host:owner/repo`), có hoặc không `.git`, có tên người dùng hoặc
token (không bao giờ được chép) và cổng (giữ với `http` và `https`, bỏ với ssh). Kết quả là `https`, trừ khi địa
chỉ là `http` trên máy chủ không thuộc ba nơi công khai. Đường dẫn được mã hóa phần trăm từng byte (mọi thứ trừ
`A-Za-z0-9-._~` và dấu gạch chéo giữa các đoạn), nên liên kết là URL hợp lệ dù file tên gì. Mỗi trang đặt số dòng
thế này (cũng viết trong Javadoc của lớp):

| Trang | Máy chủ | Liên kết |
|---|---|---|
| GitHub | `github.com`, nhãn đầu `github` | `https://host/owner/repo/blob/COMMIT/path#L12-L20`, một dòng `#L12` |
| GitLab | `gitlab.com`, nhãn đầu `gitlab` | `https://host/group/sub/project/-/blob/COMMIT/path#L12-20`, một dòng `#L12` |
| Bitbucket Cloud | `bitbucket.org` | `https://bitbucket.org/workspace/repo/src/COMMIT/path#lines-12:20`, một dòng `#lines-12` |

Máy chủ khác không cho liên kết: Bitbucket Server và Gitea dùng dạng khác và chưa được làm.

`Permalink.pullRequest(remote, branch)` (task 4.11) là trang mở pull request từ một nhánh: GitHub
`https://host/owner/repo/compare/BRANCH?expand=1`, GitLab
`https://host/group/project/-/merge_requests/new?merge_request%5Bsource_branch%5D=BRANCH`, Bitbucket
`https://bitbucket.org/workspace/repo/pull-requests/new?source=BRANCH` (tên nhánh được mã hoá, cả dấu gạch chéo ở
hai trang nhận nó trong query). Nhánh trống, hoặc tên git sẽ từ chối, không cho gì. Luật: trang có tên nhánh.

### `Patch` (thuần)

`Patch(List<Hunk> hunks, boolean binary)` là các thay đổi của một file. `Hunk(oldStart, newStart,
List<Line> lines)` tự đánh số như header `@@`, và số dòng của nó tính từ các dòng, nên không thể lệch nhau.
`Line(kind, text, newline)` giữ được `\ No newline at end of file`, nên stage một hunk là chính xác.

- `Patch.parse(diff)` đọc unified diff của một file.
- `patch.render(path)` in nó ra như git, đặt đường dẫn trong ngoặc kép ở chỗ git làm vậy; `git apply
  --cached` nhận nó (spike có kiểm tra). Đó là cách stage một hunk.
- `patch.apply(text)` áp dụng nó chính xác, hoặc không trả gì. Dùng để hoàn tác một hunk trong buffer.
- `Patch.of(script, context)` dựng hunk từ một diff theo dòng của cả file, đúng dạng `lotus.agent.Diff.lines`
  đang tạo ra. Gutter cần nó để diff buffer với văn bản gốc ngay trong tiến trình.

### `Gutter` (thuần)

`Mark(from, to, kind)` đánh dấu các dòng của buffer (đếm từ 0, không gồm `to`) là `ADDED` hoặc `MODIFIED`,
hoặc là một điểm `REMOVED` giữa hai dòng. `Gutter.marks(patch)` chuyển hunk thành dấu, mỗi đoạn thay đổi một
dấu. `Gutter.follow(marks, edit)` dời các dấu theo một lần sửa dòng (`Edit(from, to, lines)`, hoặc
`Edit.between(before, after)`), để chúng nằm đúng dòng giữa hai lần diff.

### `GitPort` (hiệu ứng)

```java
public interface GitPort {
    boolean available();
    Optional<Path> root(Path folder) throws IOException;
    Git.Status status(Path root) throws IOException;
    List<Git.Branch> branches(Path root) throws IOException;
    List<Git.Worktree> worktrees(Path root) throws IOException;
    Optional<String> show(Path root, Git.Rev rev, String path) throws IOException;
    Patch diff(Path root, Git.Compare compare, String path, int context) throws IOException;
    List<Git.Commit> blame(Path root, String path, String text) throws IOException;
    List<Git.Remote> remotes(Path root) throws IOException;
    List<Git.Commit> history(Path root, String path) throws IOException;   // mới nhất trước, tối đa Git.HISTORY_LIMIT
    void stage(Path root, List<String> paths) throws IOException;
    void unstage(Path root, List<String> paths) throws IOException;
    void apply(Path root, String path, Patch patch, Apply how) throws IOException;   // STAGE, UNSTAGE, DISCARD
    String commit(Path root, String message, boolean amend) throws IOException;
    void switchTo(Path root, String branch, boolean create) throws IOException;
    void push(Path root, String remote, String branch) throws IOException;   // --set-upstream, không bao giờ hỏi
    void addWorktree(Path root, Path at, String branch, String base) throws IOException;
    void removeWorktree(Path root, Path at, boolean force) throws IOException;
    GitPort NONE = ...;   // không có git, không đâu là repository
}
```

Mọi phương thức đều có thể chặn, nên view chỉ chạm tới nó qua command, như với `LanguagePort`. Lỗi là một
`GitException` (một `IOException`) mang nguyên thông báo của git, được `Cmd.perform` chuyển thành một
`Result` lỗi để hiện toast:

```java
Cmd.perform(() -> env.git().status(root), r -> new GitRead(root, r))
```

## Các luật

Mỗi luật là một test `@Property` trong `lotus-git/src/test/java/lotus/git`.

| Luật | Test |
|---|---|
| `status(render(s)) == s`, và tương tự cho branch, worktree, blame, remote và history | `GitLawsTest` |
| `origin(remotes)` là remote tên `origin`, nếu không thì remote đầu tiên, nếu không thì không gì cả | `GitLawsTest` |
| Permalink là URL hợp lệ với mọi đường dẫn, phần đường dẫn của nó giải mã lại thành đường dẫn trong repository, commit và đường dẫn file, phần fragment gọi đúng các dòng đó, và mọi dạng của một địa chỉ cho cùng một liên kết | `PermalinkLawsTest` |
| `Tint.combine` kết hợp được, với `CLEAN` là phần tử đơn vị; màu của một thư mục là kết hợp của mọi thứ bên dưới nó | `GitLawsTest` |
| `Patch.parse(p.render(path)) == p`, với đường dẫn có dấu cách, ngoặc kép, gạch chéo ngược và ký tự ngoài ASCII | `PatchLawsTest` |
| `Patch.of(script, c)`: hunk theo thứ tự, không chồng nhau, nằm trong cả hai văn bản, mọi thay đổi đều nằm trong một hunk, ngữ cảnh đúng như git; `of(script, c).apply(old) == new` | `PatchLawsTest` |
| Các dấu theo thứ tự, nằm trong buffer, giữa hai dấu có một dòng không đánh dấu; `ADDED` và `MODIFIED` phủ đúng các dòng được thêm | `GutterLawsTest` |
| `follow` giữ nguyên các dấu phía trên chỗ sửa, dời các dấu phía dưới theo số dòng thêm bớt, đánh dấu mọi dòng nó viết, vẫn giữ các luật trên; một lần sửa không đổi gì thì không đổi gì | `GutterLawsTest` |

`GitCliSpikeTest` là một spike, không phải port. Nó chạy git đã cài trên một repository nháp: một commit đi
trước upstream, một nhánh có upstream đã bị xoá, một linked worktree bị khoá có dấu cách trong đường dẫn,
một lần đổi tên đã stage, một file khác nhau ở HEAD, index và trên đĩa, và một file chưa theo dõi. Nó kiểm
tra rằng mọi lệnh `Git.Args` parse ra đúng những gì có ở đó, từ checkout chính và từ bên trong linked
worktree. Một property 40 lần thử diff các văn bản sinh ngẫu nhiên bằng `git diff --no-index` rồi áp dụng
patch đã parse. Git nhận output của `Patch.render` bằng `git apply --cached`. Nó bỏ qua khi git không chạy.

## Ghi chú cho task 4.2, cái port

- **Tìm git.** App mở từ Dock nhận một `PATH` ngắn, nên dùng `PATH` của login shell, như
  `LspClients.searchPath` đã làm, rồi `/opt/homebrew/bin`, `/usr/local/bin`, `/usr/bin`. Trên macOS,
  `/usr/bin/git` là một stub khi thiếu command line tools, và chạy nó sẽ mở hộp thoại cài đặt của Apple. Kiểm
  tra `xcode-select -p` trước khi dùng nó. Máy này đã cài công cụ đó, nên hộp thoại kia chưa được thấy ở đây.
  Chạy `git --version` một lần và yêu cầu 2.36.
- **Thiếu git hoặc git quá cũ.** `available()` là false. Panel git, dấu ở gutter và màu ở cây thư mục đều ẩn,
  và một toast hướng dẫn cài git (`xcode-select --install` hoặc Homebrew trên macOS, Git for Windows, gói của
  bản phân phối trên Linux). Ngoài ra không gì thay đổi.
- **Git in ra đường dẫn thật.** Nó giải các symbolic link: một thư mục tạm `/var/folders/...` trên macOS trở
  về thành `/private/var/folders/...` từ `worktree list` và `rev-parse --show-toplevel`. So các đường dẫn đó
  với `Path.toRealPath()` của thư mục. `HarnessTest.projectsShowBranchesAndWorktreesOpen` cũng hỏng trên máy
  này ở `main` (dòng 488), có lẽ vì lý do này; chưa kiểm tra thêm.
- **Đọc không giữ khoá.** Mọi lệnh đọc trong `Git.Args` đều truyền `--no-optional-locks`, nên làm mới status
  không bao giờ giữ `index.lock` khi người dùng hay một agent đang chạy git.
- **Ghi được tuần tự hoá theo repository** (theo git dir chung, nên một worktree và checkout chính dùng chung
  một khoá): hai cú bấm nhanh vào Stage và Commit không được tranh nhau `index.lock`.
- **Môi trường.** `GIT_TERMINAL_PROMPT=0`, để git không bao giờ chờ một terminal không tồn tại. Standard input
  đóng, trừ `blame`, lệnh đọc buffer từ đó. Mọi lần gọi đều có timeout (10 s cho lệnh đọc, như
  `Pad.Shell.git` hiện nay).
- **Thông tin đăng nhập**, khi có fetch và push: dòng lệnh dùng nguyên helper và `ssh-agent` của người dùng.
  Một câu hỏi cần người dùng trả lời (passphrase, lần đăng nhập đầu) cần `GIT_ASKPASS` trỏ tới một helper
  nhỏ hỏi qua Lotuspad. Đó là một task sau.

## Cái engine (task 4.2)

`lotus.git.GitCli` hiện thực `GitPort` trên dòng lệnh. Nó là lớp vỏ OOP: một giá trị bốn trường (chương trình,
giới hạn thời gian, giới hạn đầu ra, môi trường thêm), không giữ trạng thái đã phân tích. Mỗi lần đọc là một
lần chạy git với các đối số của `Git.Args`, rồi một parser thuần. `GitCli.onPath()` tìm git trên `PATH`, rồi
trong `/opt/homebrew/bin`, `/usr/local/bin` và `/usr/bin`; `GitCli.at(path)` nhận một đường dẫn (`PATH` của
login shell do `lotus-pad` đọc, vì module này không có phụ thuộc). `withTimeout`, `withMaxOutput` và
`withEnvironment` trả về một engine khác.

- **Chạy một lệnh.** Thư mục làm việc là root. Môi trường là của người gọi trừ `GIT_DIR`, `GIT_WORK_TREE`,
  `GIT_INDEX_FILE`, các biến thư mục object, `GIT_EXTERNAL_DIFF`, `GIT_ASKPASS`, `SSH_ASKPASS`, `LANGUAGE` và
  `GIT_TRACE*`, cộng `LC_ALL=C`, `GIT_TERMINAL_PROMPT=0`, `GCM_INTERACTIVE=never`, `SSH_ASKPASS_REQUIRE=never`,
  `GIT_EDITOR=false`, `GIT_SEQUENCE_EDITOR=false`, `GIT_MERGE_AUTOEDIT=no`, `GIT_PAGER=cat`, `PAGER=cat`,
  `GIT_OPTIONAL_LOCKS=0` và `GIT_LITERAL_PATHSPECS=1` (file tên `a*.txt` không phải glob), rồi phần thêm của
  người gọi, thắng mọi thứ. Mọi lệnh bắt đầu bằng `-c color.ui=false -c core.quotePath=false`. Standard input
  đóng ngay (blame ghi buffer vào đó). Đầu ra và lỗi mỗi cái do một virtual thread đọc, nên pipe đầy không chặn
  được git.
- **Byte.** UTF-8, byte không hợp lệ thành U+FFFD. Vì vậy đường dẫn từ `status` chỉ sống sót khi là UTF-8, điều
  git trên macOS và Windows luôn có; tên Latin-1 trên Linux ra sai. Đầu ra giới hạn 64 MiB (lần gọi hỏng, git bị
  huỷ); văn bản lỗi giữ 64 KiB đầu.
- **Thời gian và huỷ.** 10 s mỗi lệnh, tính tới khi git thoát. Quá hạn thì git và những gì nó đã khởi chạy bị huỷ
  (`ProcessHandle.descendants()`, vì một filter hay hook có thể giữ pipe mở) và lần gọi hỏng với "git ... took
  longer than 10.0 s and was stopped". Một thread bị interrupt khi đang chờ sẽ huỷ process, giữ cờ interrupt và
  hỏng với "was cancelled": command latest-wins huỷ một lệnh đọc theo cách đó.
- **Nhiều lệnh cùng lúc.** Thread nào cũng được, bao nhiêu lần gọi cũng được: mỗi lần là một process riêng, và
  lệnh đọc không giữ khoá. Không giới hạn số lệnh chạy chung (command nào muốn thì tự giới hạn).
- **Mã thoát.** Số 0 là một câu trả lời. Mã khác là `GitException` với thông báo của chính git (văn bản lỗi, hoặc
  "git ... failed (exit n)" khi nó không in gì), trừ khi mã đó là một câu trả lời; khi ấy một câu hỏi thứ hai gửi
  cho git quyết định, không đọc thông báo: `root` là rỗng ngoài repository (thoát 128 kèm "not a git repository"
  hoặc "must be run in a work tree"; "dubious ownership" là lỗi); `show` rỗng khi `cat-file --batch-check` trả
  lời "missing" hoặc một kiểu không phải blob (thư mục, submodule), nên đường dẫn không có, revision không biết,
  chưa có commit và mục index đang xung đột đều là rỗng, còn lỗi thật vẫn ném; `diff` với HEAD trước commit đầu
  tiên so cây rỗng (`hash-object -t tree`) với working tree, và ngoài repository thì git diff sẽ so hai file,
  nên một diff hỏng trước hết hỏi `rev-parse --git-dir` rồi hỏng với thông báo đó; `blame` của file không có
  trong HEAD là mỗi dòng của buffer một commit chưa commit ("Not Committed Yet", id toàn số 0, như git gọi).
  Parser từ chối thứ git in ra là một lỗi nêu tên record. Gọi với thư mục không tồn tại là "Not a folder: ...".
  Git không khởi động được là `GitException.notInstalled()` với thông báo `GitPort.NONE` dùng.
- **Available.** `git --version` từ 2.36; với `/usr/bin/git` trên macOS thì `xcode-select -p` phải thành công
  trước, nên cái stub mở hộp thoại của Apple không bao giờ bị chạy. Không nhớ đệm: mỗi lần hỏi lại (khoảng
  10 ms).
- **Ghi** (task 4.4). Mỗi lệnh chạy tham số của `Git.Args` (`stage`: `add -A`; `unstage`: `restore --staged`,
  hoặc `rm --cached` trước commit đầu tiên; `apply`: `apply --cached [-R]` hoặc `apply -R` với patch ở đầu vào
  chuẩn; `commit --cleanup=strip -F -` với message ở đầu vào chuẩn, hoặc `commit --amend --no-edit` khi amend với
  message trống; `switch [-c]`; `worktree add --lock -b` và `worktree remove`), giữ một khoá cho mỗi repository:
  theo thư mục git chung (`rev-parse --git-common-dir`), nên một worktree liên kết và checkout chính không bao giờ
  tranh nhau `index.lock`. Hook chạy như người dùng cấu hình; không bao giờ mở editor. Tên nhánh mà git sẽ đọc như
  một option hay một khoảng thì bị từ chối trước khi chạy git.
- **Đổi sau spike.** `Args.diff` truyền thêm `--no-textconv`: driver textconv sẽ in diff của thứ `show` không
  trả về, và patch không áp được lên văn bản.

## Panel git (task 4.4)

Sidebar của editor có hai trang, Files và Git, đổi ở phần đầu của nó (nút Git đếm số thay đổi; palette có Show Git
Panel). `lotus.pad.GitPanel` là trang đó: model và update thuần (`GitPanel.State` trong `Projects.State`: đang hiện,
message, amend, đang bận, tên nhánh mới khi ô của nó đang mở), git chạy trong command. Nó không tự đọc status: nó
liệt kê `Changes.State.repo`, status mà màu cây thư mục đã dùng, và hỏi lại sau mỗi thay đổi (`Changes.refresh`),
nên panel, màu cây và lề luôn khớp nhau.

- **Nhóm.** `GitPanel.lists(status)`: xung đột merge, thay đổi đã stage (các entry có `staged()`), thay đổi
  (`unstaged()`, kể cả file chưa theo dõi). File đổi ở cả hai phía có trong cả hai; file bị bỏ qua không có trong
  nhóm nào. Mỗi dòng hiện icon, tên, thư mục (cắt ở đầu), chữ cái của git cho phía đó, và một nút chuyển nó sang
  phía kia; tiêu đề mỗi nhóm có số đếm và một nút cho cả nhóm.
- **Diff của một file.** Bấm một dòng mở `GitPanel.Diff`, dialog các hunk của file ở phía đó
  (`diff(root, STAGED | UNSTAGED, path, 3)`). Mỗi hunk được stage hoặc bỏ stage (`GitPanel.hunk` là riêng nó, cho
  `apply`), hoặc huỷ, việc cần bấm lần hai vào "Discard for good". Dialog đọc lại file sau mỗi thay đổi và đóng khi
  phía đó không còn gì. File chưa theo dõi hoặc file xung đột thì mở trong editor.
- **Commit.** Message nhiều dòng (nhận focus khi panel mở), ⌘↩ hoặc nút. `GitPanel.canCommit`: có thứ đã stage và
  có message, hoặc Amend trên kho đã có commit (message trống giữ message cũ), không xung đột, không có commit đang
  chạy. Thành công thì xoá message và báo "Committed <id>"; thất bại (một hook từ chối) giữ message và hiện lời của
  git.
- **Nhánh.** Dòng nhánh mở một menu đọc lúc mở (`Menus.Branches`): nhánh local, nhánh hiện tại có dấu tích và
  mỗi nhánh đi trước hay sau bao nhiêu, nhánh remote chưa có bản local (`git switch` tạo nhánh local theo dõi nó),
  và New Branch…, một ô dưới dòng nhánh (`GitPanel.validBranch` từ chối những tên mà kiểm tra của chính git hay từ
  chối nhất).

Luật (`GitPanelLawsTest`): các nhóm liệt kê mọi entry trừ entry bị bỏ qua, nhóm staged đúng là các entry đã stage
và nhóm thay đổi đúng là các entry chưa stage; tên mà panel nhận thì `Git.Args` cũng nhận; Commit không bao giờ chạy
khi không có gì để commit, message trống (trừ khi amend), có xung đột hoặc đang bận; một hunk của patch chính là hunk
đó. `GitEndToEndTest` chạy trên kho thật: stage, commit bằng bàn phím, stage một trong hai hunk, huỷ ở lần bấm thứ
hai, tạo nhánh mới từ ô nhập và quay lại qua menu, và một hook pre-commit từ chối.

## Blame và diff với HEAD (task 4.5)

`lotus.pad.Blame` đặt git cạnh caret, như Zed và GitLens. State của nó là `Changes.State.blame`, một `Blame.Entry`
cho mỗi file (`Asking`, `Known` với một commit cho mỗi dòng, hoặc `Failed`), mỗi entry nói về một nội dung và một
HEAD.

- **Dòng có caret.** Ai đổi nó lần cuối và khi nào, hiện mờ sau chữ: `Author, 2026-11-30 · subject` (tiêu đề cắt ở
  60 ký tự), hoặc "You, not committed yet" cho dòng đã đổi trong editor hoặc trên đĩa. Đó là một `Ghost` (task 6.6)
  ở cuối dòng, nên không đẩy gì đi; phần dự đoán cuối dòng được ưu tiên, và vùng chọn che nó đi.
- **Khi nào hỏi git.** Sau mỗi message, `Blame.follow` xem file đang hiện: khi entry không nói về nội dung và HEAD
  hiện tại, nó thành `Asking` và một `Due` tới sau 500 ms; `Due` cho nội dung đã gõ tiếp thì không hỏi gì. Đây là
  blame của buffer (`GitPort.blame` đọc nội dung từ input, `--contents -`), nên các dòng không bao giờ lệch khỏi nội
  dung và dòng chưa lưu là chưa commit. Chỉ file mà `Changes` đã đọc (có trong HEAD hoặc mới) mới được hỏi: không hỏi
  ngoài kho, cho file nhị phân hoặc trên 2 triệu ký tự. Lỗi thì không hiện gì.
- **Show Commit for Line** mở commit đổi dòng có caret lần cuối trong dialog commit của lịch sử file
  (`FileGit.OpenCommit`); dòng chưa commit thì báo như vậy.
- **Compare with HEAD** mở buffer, đã lưu hay chưa, so với bản gốc mà gutter đã giữ (`Harness.HeadView`, kèm các
  hunk và số dòng); file không có trong HEAD thì báo như vậy.
- Cả hai có trong menu chuột phải, sau View File History, và trong palette, cùng Toggle Line Blame. "Blame the
  caret's line" trong Settings (`Prefs.blame`, mặc định bật) tắt nó.

Luật (`BlameLawsTest`): nhãn là một dòng, tác giả đứng đầu, dài không quá giới hạn của tiêu đề; cuối dòng nằm trên
dòng đó, ở dấu xuống dòng hoặc cuối nội dung. `GitEndToEndTest` chạy trên kho thật: dòng đã commit ghi tác giả và
commit, dòng đã đổi là chưa commit, một lần sửa che blame cho tới khi nội dung đứng yên, Show Commit for Line và
Compare with HEAD mở dialog của chúng, và setting tắt nó.

## Review một phiên (task 4.11)

`lotus.pad.Review` là một dialog cho cả phiên: model và update thuần (`Review.Open`, một `Harness.Dialog`: phiên,
các ghi chú, ghi chú đang viết, message commit, việc đang chạy, việc vừa rồi ra sao); git và model chạy trong
command. Nó mở từ nút Review cạnh danh sách file đã đổi ở panel bên, Review All ở tab Changes, hoặc Review Session
Changes trong palette.

- **Mọi file.** Các thay đổi chưa review của phiên, xếp theo đường dẫn, mỗi file có số dòng, Reject và Accept cho
  cả file, Open, và các hunk với Reject và Accept (các message của task 3.4, nên hunk bị từ chối rời file qua
  `Merge.three` như trước). Vẽ tối đa 4.000 dòng.
- **Comment.** Bấm một dòng (thêm, xoá hay không đổi) mở một ô dưới nó; Enter giữ ghi chú (`Review.Note`: đường
  dẫn, số dòng trong văn bản mới hoặc, với dòng bị xoá, văn bản cũ, dòng được trích, lời comment), bấm vào ghi chú
  để sửa, ghi chú bị xoá trắng thì mất. Mỗi dòng một ghi chú (`Review.saved`). Send gửi agent mọi ghi chú, kể cả
  ghi chú đang viết, thành một yêu cầu (`Review.request`: theo file và dòng, mỗi cái `path:line`, dòng được trích và
  lời comment), qua đường của composer, nên phiên đang bận sẽ xếp hàng nó; bản nháp của người dùng vẫn ở composer.
  Ghi chú sống trong dialog: đóng mà chưa gửi thì mất.
- **Commit.** Một message, hoặc Suggest: model viết từ diff của phiên (`AgentPort.summarize`, cắt ở 12.000 ký tự,
  `Review.message` bỏ code fence hoặc dấu nháy). Commit chỉ stage những file phiên đã đổi mà git thấy là đổi
  (`Review.paths`: tính từ gốc kho, kể cả file trong thư mục chưa theo dõi) rồi commit chúng cùng những gì đã stage
  sẵn; các thay đổi khác của người dùng vẫn giữ nguyên. Nó bị từ chối khi agent đang làm, hoặc khi git không thấy
  file nào của phiên thay đổi. Sau đó mọi thay đổi của phiên tính là đã review và status được đọc lại.
- **Pull request.** Create Pull Request đọc nhánh (từ chối khi detached hoặc trên `main` hay `master`), push nó lên
  `origin` (hoặc remote đầu tiên) với `--set-upstream`, và mở `Permalink.pullRequest` trong trình duyệt; remote ở
  site không biết thì vẫn push và dialog nói vậy.
- Kết quả của từng việc là một dòng trong dialog, không phải toast, vì toast sẽ che nút; commit hay push kết thúc
  sau khi dialog đã đóng thì báo bằng toast.

Luật (`ReviewLawsTest`): yêu cầu có chỗ và lời của mọi ghi chú, đúng thứ tự; lưu ghi chú giữ mỗi dòng một ghi chú,
có ghi chú vừa lưu; commit chỉ lấy đường dẫn vừa của phiên vừa của git. `ReviewTest` chạy trên kho thật có `origin`
fetch từ địa chỉ GitHub và push vào một kho bare: hai comment (một cái còn đang viết) gửi thành một yêu cầu mà bản
nháp vẫn giữ, một message được gợi ý, commit riêng file của phiên, pull request bị từ chối trên `main` rồi được
push từ một nhánh và mở trang của nó.

## Mỗi task dùng nó thế nào

| Task | Dùng |
|---|---|
| 4.2 status, diff, nhánh | dựng `GitPort` chạy dòng lệnh; thêm `GitPort git` vào `Pad.Env` với mặc định `GitPort.NONE`; `status`, `branches`, `diff` |
| 4.3 dấu ở gutter, trạng thái cây | khi mở hoặc lưu file, và khi HEAD hay index đổi: `show(root, Rev.INDEX, path)` lấy văn bản gốc. Mỗi lần sửa: `Gutter.follow` ngay trong `update`, rồi một command latest-wins diff văn bản gốc với buffer (`lotus.agent.Diff.lines` sang `Patch.Line`, rồi `Patch.of(script, 0)` và `Gutter.marks`). Panel thư mục: `tints(status)` |
| 4.4 stage, commit, đổi nhánh | `status` chia theo `staged()` và `unstaged()`; `stage` và `unstage` theo file; `diff(root, compare, path, 3)` rồi `apply(.., STAGE / UNSTAGE / DISCARD)` theo hunk; `commit`; `branches` và `switchTo` |
| 4.5 blame, diff với HEAD | `blame(root, path, bufferText)`, để các dòng chưa lưu hiện là chưa commit; bản gốc `show(root, Rev.HEAD, path)` mà gutter đã giữ, so với buffer |
| 4.10 mỗi phiên agent một worktree | `addWorktree(root, at, "lotus/<session>", "HEAD")` (bị khoá), agent của phiên nhận `at` làm gốc; `worktrees` cho panel projects; `removeWorktree` khi đóng phiên |
| 4.11 review và commit từ một phiên | các `FileChange` của chính phiên cho diff; `root`, `status`, `stage` và `commit` trong thư mục của phiên; `remotes` và `push` cho pull request |

Ba lời gọi tự phát sẽ chuyển sang ở 4.2, không phải bây giờ:

- `Pad.Shell.git` (chạy `git args` bất kỳ trong một thư mục) bị bỏ; `Projects.read` gọi `GitPort.worktrees`,
  còn `Projects.Git`, `Projects.Worktree` và `Projects.parse` nhường chỗ cho `Git.Worktree` và `Git.worktrees`.
- `Codex.committed` (`git show HEAD:path`) gọi `GitPort.show(root, Rev.HEAD, path)`.
- `HarnessTest` chạy git để dựng fixture; nó có thể giữ nguyên.

## Lề diff và màu cây thư mục (task 4.3)

`Changes` của `lotus-pad` (state nằm trong `Projects.State`, port trong `Pad.Env.git`). Chỗ khác với bảng ở trên:

- **Gốc so sánh là HEAD**, không phải index (bảng ghi `Rev.INDEX`): một thanh nghĩa là "khác với commit cuối", và stage một file không đổi thanh của nó. Gốc được đọc khi mở file (`root` và `show`, hai tiến trình), và đọc lại cho mọi file đang mở khi một lần status cho thấy HEAD ở commit khác (commit, checkout, reset).
- **Gõ phím không bao giờ hỏi git.** Dấu đi theo từng lần sửa qua `Gutter.follow`, trên các dòng không tính dòng trống sau dấu xuống dòng cuối (diff theo dòng không có dòng đó, nên gõ lên nó là dòng thêm chứ không phải dòng sửa). Sau 300 ms không sửa, dấu chính xác đến từ `lotus.agent.Diff` sang `Patch.of(script, 0)` sang `Gutter.marks`, trong một command. `lotus.agent.Diff` chưa chuyển vào `lotus.git` (câu hỏi mở 1): `lotus-pad` phụ thuộc cả hai.
- **File mà HEAD không có** hiện mọi dòng là thêm khi status nói nó chưa theo dõi hoặc đã add (file trong thư mục chưa theo dõi cũng tính), và không hiện gì khi nó bị ignore hoặc kho chưa có commit. File ngoài kho, file nhị phân, file trên 2 triệu ký tự và mọi lỗi đều không hiện gì và không báo gì.
- **Một status cho mỗi kho**: `git status --ignored` (đường dẫn bị ignore thì mờ, không tô thư mục chứa nó). Một máy trạng thái thuần, `Changes.Run` (`IDLE`, `RUNNING`, `AGAIN`), giữ đúng một lệnh chạy và biến một loạt yêu cầu thành một lần chạy nữa. Hỏi khi khởi động, khi thư mục đang mở đổi, khi watcher báo thay đổi, và sau khi lưu. Lần đọc lỗi giữ câu trả lời cuối.
- **`.git` được theo dõi.** `FolderWatcher` không đệ quy và `Pad.watched` chỉ liệt kê thư mục gốc, các thư mục đang mở và thư mục của file đang mở, nên commit không ai thấy. Status giờ mang theo `Changes.gitFolders`: `.git` (HEAD, index và thông điệp được ghi ở đó) và `.git/refs/heads` (ref của nhánh), hoặc với worktree liên kết là thư mục mà file `.git` của nó trỏ tới. `GitEndToEndTest` cho thấy watcher báo việc stage và một commit.
- **Không thấy:** sửa trong thư mục mà panel đang đóng (watcher không đệ quy) không làm đổi màu cho tới khi có gì khác hỏi status. Thư mục của git được theo dõi bằng cách thăm dò trên macOS (hai giây), như mọi thư mục.
- **Tìm git.** `Lotuspad.git(path)` lấy `git` đầu tiên trong `PATH` của login shell như `LspClients.searchPath` đọc, nếu không thì `GitCli.onPath()`; nếu git đó không chạy được (`available()`: thiếu, cũ hơn 2.36, hoặc bản stub của macOS khi chưa có command line tools, thứ mà `rev-parse` sẽ chạy và làm mở hộp thoại của Apple) thì port là `GitPort.NONE` và Lotuspad không hiện gì của git, không có toast. Chỉ hỏi một lần, khi khởi động.

## Menu của editor (task 4.3 trở đi)

Menu chuột phải trên văn bản của Lotuspad đọc git cho hai mục. Model giữ repository mà lần đọc status gần nhất
tìm thấy (`Changes.Repo`, nay kèm remote `origin`, đọc cùng status qua `GitPort.remotes`; đọc remote lỗi thì để
trống và không bao giờ làm hỏng status), nên menu có thể hiện **Copy Permalink to Line** và **View File History**
bị làm mờ khi file không thuộc repository nào hoặc repository không có remote, mà không cần hỏi git.

- **Copy Permalink to Line** đọc lại git khi được chọn, trong một command (`FileGit.read`): `root`, `remotes` và
  `status`, nên commit là HEAD ngay lúc này và trạng thái file (`changed` khi status liệt kê nó) là mới. Sau đó
  `Permalink.of` dựng liên kết. Máy chủ lạ, repository không có remote hoặc chưa có commit, và file không thuộc
  repository nào thì không chép gì và báo; file có thay đổi chưa commit vẫn có liên kết kèm thông báo rằng liên
  kết trỏ tới các dòng đã commit. Câu trả lời bị bỏ nếu văn bản hoặc vùng chọn đã đổi trong lúc chờ.
- **View File History** hỏi `history(root, path)` và liệt kê các commit trong cùng thanh với Find References
  (`Code.Commits`). Nhấp vào một commit thì đọc file tại commit và tại commit cha của nó
  (`show(root, Ref(oid), path)` và `Ref(oid + "^")`; file mà commit cha không có thì rỗng, nên commit đầu tiên của
  file là toàn bộ thêm vào) và mở `Harness.CommitView`, dialog diff của agent ở chế độ chỉ đọc.

## Câu hỏi còn mở

1. Diff theo dòng đặt ở đâu. `lotus.agent.Diff` (Myers) cấp dữ liệu cho `Patch.of` để vẽ gutter. Khi
   `lotus-agent` phụ thuộc `lotus-git`, có nên chuyển `Diff` vào `lotus.git` để chỉ còn một diff theo dòng?
2. File chưa theo dõi trong repository lớn. `Git.Args.STATUS` giữ mặc định của git (`-unormal`: một thư mục
   chưa theo dõi là một mục). Panel commit có thể muốn từng file (`-uall`), tức 20.910 mục trong repository
   đã đo ở trên. *4.2 đã chốt:* engine giữ `-unormal`; 4.4 quyết định có đòi nhiều hơn không.
3. File bị ignore trong panel thư mục (làm mờ, như VS Code) cần `--ignored`, một lần status thứ hai hoặc một
   cờ. *4.2 để ngỏ:* `GitPort.status` không bao giờ truyền `--ignored`; parser đọc các bản ghi `!` (đã thử trên
   đầu ra thật của git), nên một phương thức thứ hai hay một cờ trên port là việc của 4.3. *4.3 đã chốt:* `GitPort.status(root, ignored)`, một phương thức mặc định bằng `status(root)` cho port không phân biệt được, `--ignored` trong `GitCli`.
4. Bản git cũ nhất Lotuspad hỗ trợ: 2.36 (vì `worktree list -z`), hay cũ hơn kèm đường lui. *4.2 đã chốt:*
   2.36, `available()` là false khi thấp hơn, không có đường lui.
5. Tên nhánh cho worktree của agent (`lotus/<session>`?) và chỗ đặt chúng trên đĩa (bên cạnh project, như các
   worktree của chính kế hoạch này, hay trong thư mục dữ liệu của app).
