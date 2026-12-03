# Pseudo-terminal cho Lotuspad: dùng Foreign Function API, không dùng pty4j

> Bản tiếng Anh cho agent: [pty.md](pty.md).

Quyết định cho task 4.6 trong kế hoạch Lotuspad, ngày 2026-12-02. Terminal tích hợp (4.8, 4.9) và các lệnh
chạy nền của agent (3.11) cần khởi động tiến trình, gửi input, đọc output, đổi kích thước terminal và dừng
tiến trình. Tài liệu này chọn cách Lotuspad có pseudo-terminal (pty), ghi lại những gì một spike cho thấy
trên máy thật, và mô tả process port mà các task sau xây lên.

## Quyết định

Lotuspad mở pseudo-terminal qua Foreign Function and Memory API của Java (FFM), không có thư viện native
riêng và không thêm phụ thuộc nào. Trên macOS và Linux nó gọi `posix_openpt` và `posix_spawnp` của thư viện
C. Trên Windows nó sẽ gọi ConPTY trong `kernel32.dll`. Code nằm trong một module mới, `lotus.process`, sau
interface `ProcessPort`. Không dùng pty4j.

Các lý do, xếp theo mức nặng nhẹ:

1. Code FFM nhỏ và đã chạy được trên cả hai hệ POSIX. Phần pty của spike khoảng 350 dòng, không tính dòng
   trống và chú thích (90 dòng binding, 264 dòng engine). Một file nguồn dùng cho cả macOS và Linux, chỉ
   khác nhau sáu hằng số. Nó cho cùng một báo cáo trên macOS 27.2.1 (arm64) và trên Linux (glibc 2.43,
   aarch64, trong Docker).
2. pty4j mang theo những file ta phải phát hành, ký và tin tưởng: một `libpty.dylib`, một file chạy
   `pty4j-unix-spawn-helper`, và các binary cho Windows. Nó còn thêm JNA và jna-platform, và đòi một bản
   thư viện chuẩn Kotlin mới hơn bản AgentScope đang kéo về. Khi chạy, nó chép dylib và helper vào một thư
   mục mới dưới `$TMPDIR` và không bao giờ xoá thư mục đó.
3. Repo đã gọi code native theo cách này. `Objc` và `MacApp` trong `lotus.desktop` gọi AppKit qua FFM, và
   `Lotuspad.app` đã khởi động với `--enable-native-access=ALL-UNNAMED`.
4. Lần khởi động đầu qua FFM mất 9 đến 15 ms. Lần khởi động đầu qua pty4j trên JVM nguội mất 250 đến 500
   ms. Lần thứ hai trong cùng JVM mất 8 ms, nên phần thời gian thêm chỉ tốn một lần mỗi khi mở app.

Cái ta bỏ lại là phần hỗ trợ Windows của pty4j, vốn chạy được ngay và có nhiều năm IntelliJ đứng sau. Code
ConPTY bằng FFM chưa có, và tôi không thể test code Windows nào ở đây. Đó là rủi ro chính. Port giới hạn rủi
ro đó: nếu ConPTY qua FFM không ổn, pty4j có thể đứng sau `ProcessPort` chỉ riêng trên Windows.

## Spike cho thấy gì

Spike là `lotus-process/src/test/java/lotus/process/spike/PtySpike.java`. Đây là code dùng một lần, không
phải bản cài đặt thật. `PtySpikeTest` chạy nó trong mọi lần build trên macOS hoặc Linux và kiểm tra những
điều dưới đây. Tôi chỉ chạy test đó qua Maven trên macOS. Trên Linux tôi chạy báo cáo bên dưới và đọc nó.
Để tự in báo cáo, chạy lệnh này trong `lotus-process/` sau `mvn -q -pl lotus-process -am verify`:

```bash
java --enable-native-access=ALL-UNNAMED -cp target/classes:target/test-classes lotus.process.spike.PtySpike 100
```

Nó chạy `/bin/bash --noprofile --norc -i` trên một pty 80 x 24 và làm các bước sau:

1. Ghi lệnh và đọc câu trả lời.
2. Đổi kích thước pty thành 132 x 40.
3. Ngắt một `sleep 30` bằng Ctrl-C.
4. In chữ UTF-8 rồi thoát với mã 7.
5. Dừng một shell thứ hai từ bên ngoài khi shell đó có một job chạy nền.
6. Đóng một pty thứ ba khi một job đã disown vẫn giữ terminal mở.
7. Chạy 100 phiên ngắn `sh -c 'echo hi; exit 3'` và đếm descriptor đang mở, thread và tiến trình con
   trước và sau.

Lần chạy trên macOS:

```text
os: Mac OS X 27.2.1 aarch64, java 25.0.5.1+2-LTS
posix_spawn: 8.9 ms, first command echoed: 15.9 ms
resize -> SIGWINCH trap ran: 0.2 ms
^C interrupted the foreground sleep: 5.4 ms
stop: shell Killed[signal=1] in 1.7 ms; descendants were [91402:/bin/sleep, 91394:/bin/sleep]; background job 91394 alive 100 ms later: false
shell Exited[code=0]; disowned job 91404 alive: true; reader still blocked after the shell exited: false; close() returned in 0.1 ms
100 short sessions (sh -c 'echo hi; exit 3'): 14.61 ms each
open fds: 6 before, 6 after; threads: 6 before, 6 after; live children after: 0
tty /dev/ttys006, size 24 80 then 40 132, SIGWINCH true, ^C true, exit Exited[code=7]
```

Lần chạy trên Linux, trong `eclipse-temurin:25-jdk` dưới Docker:

```text
ldd (Ubuntu GLIBC 2.43-2ubuntu2.7) 2.43
os: Linux 7.0.14-linuxkit aarch64, java 25.0.5.1+2-LTS
posix_spawn: 14.7 ms, first command echoed: 20.7 ms
resize -> SIGWINCH trap ran: 0.1 ms
^C interrupted the foreground sleep: 5.6 ms
stop: shell Killed[signal=1] in 1.4 ms; descendants were [71:/usr/lib/cargo/bin/coreutils/sleep, 72:/usr/lib/cargo/bin/coreutils/sleep]; background job 71 alive 100 ms later: false
shell Exited[code=0]; disowned job 76 alive: true; reader still blocked after the shell exited: true; close() returned in 301.2 ms
100 short sessions (sh -c 'echo hi; exit 3'): 0.59 ms each
open fds: 6 before, 6 after; threads: 6 before, 6 after; live children after: 0
tty /dev/pts/0, size 24 80 then 40 132, SIGWINCH true, ^C true, exit Exited[code=7]
processes left in the container:
    PID    PPID STAT COMMAND
      1       0 Rs   ps
```

Phần đáng chú ý của transcript trên macOS (`\r` là ký tự về đầu dòng do terminal thêm vào):

```text
$ printf 'TTY=%s SIZE=%s\n' "$(tty)" "$(stty size)"; echo DONE1\r
TTY=/dev/ttys006 SIZE=24 80\r
$ \r\e[K$ WINCH-SEEN\r
SIZE2=40 132\r
$ sleep 30\r
^Cecho SLEEP-STATUS=$?\r
$ echo SLEEP-STATUS=$?\r
SLEEP-STATUS=130\r
$ printf 'caf\xc3\xa9 \xe2\x9c\x93\n'; exit 7\r
café ✓\r
```

### Công thức chạy được

1. `posix_openpt(O_RDWR | O_NOCTTY)`, rồi `grantpt`, `unlockpt` và `ptsname_r`. Master được đặt
   close-on-exec.
2. Tiến trình cha mở slave một lần với `O_NOCTTY | O_CLOEXEC`, đặt kích thước bằng `ioctl(TIOCSWINSZ)`,
   rồi đóng slave sau khi spawn. macOS trả `ENOTTY` (errno 25) cho `TIOCSWINSZ` trên một master mà slave
   chưa từng được mở. Một probe đã cho thấy điều đó trước và sau khi mở.
3. `posix_spawnp` đặt `POSIX_SPAWN_SETSID`, mặt nạ tín hiệu rỗng (`SETSIGMASK`) và handler mặc định cho
   mọi tín hiệu (`SETSIGDEF`). Trên macOS nó còn đặt `POSIX_SPAWN_CLOEXEC_DEFAULT`, nên tiến trình con
   không thừa kế descriptor nào khác. Trên Linux, `posix_spawn_file_actions_addclosefrom_np(3)` làm việc
   tương tự khi glibc có hàm này (2.34 trở lên). Các file action mở slave theo đường dẫn làm descriptor 0,
   chép nó sang 1 và 2, và chuyển vào thư mục làm việc. Tiến trình con là session leader mới và mở một
   terminal, nên terminal đó thành terminal điều khiển của nó. Bằng chứng là Ctrl-C tới được `sleep` đang
   chạy ở foreground. Mặt nạ tín hiệu của tiến trình con là 0 trên cả hai hệ.
4. Một platform thread đọc master bằng `poll` trên hai descriptor: master và một wake pipe. Một platform
   thread khác chờ trong `waitpid`. Cả hai lời gọi đều chặn trong code native, và một lời gọi native ghim
   virtual thread vào carrier của nó, nên hai thread này không thể là virtual thread.
5. Để dừng một tiến trình, engine chụp danh sách con cháu của nó (`ProcessHandle.descendants()`), gửi
   `SIGHUP` tới process group và tới từng con cháu, chờ một khoảng ân hạn, rồi gửi `SIGKILL`.

JVM không bao giờ gọi `fork`. Một tiến trình con fork từ JVM giữ bản sao của mọi lock mà các thread khác
đang giữ, và có thể deadlock trước khi `exec`. `posix_spawn` không chạy code Java nào trong tiến trình con.
pty4j phát hành một file chạy `pty4j-unix-spawn-helper` cho macOS, có vẻ để tránh cùng cái bẫy này. Tôi
không đọc mã nguồn của nó.

### Những sự thật các probe tìm ra

- `ioctl` và `fcntl` là hàm variadic. Trên arm64, đối số variadic đi qua stack. Thiếu
  `Linker.Option.firstVariadicArg(2)`, `ioctl(TIOCSWINSZ)` lỗi với `EFAULT` (errno 14). Có option đó thì
  chạy được.
- Man page của `poll` trên macOS viết "The poll() system call currently does not support devices." Dù
  vậy `poll` trên master của pty vẫn chạy trên macOS 27.2.1. Nó báo `POLLIN` khi có output, và
  `POLLIN | POLLHUP` (17) sau khi slave đóng. Các bản macOS cũ hơn chưa được test.
- Trên macOS, `close(master)` từ một thread trong khi thread khác đang chặn trong `read(master)` làm probe
  treo cho tới khi bị giết sau 60 giây. Vì vậy phải đánh thức thread đọc qua pipe, không bao giờ bằng cách
  đóng descriptor của nó.
- macOS thu hồi terminal khi session leader thoát. Thread đọc thấy end of file dù một `sleep` đã disown
  vẫn giữ terminal mở. Linux không thu hồi, nên thread đọc bị chặn cho tới khi wake pipe giải phóng nó sau
  300 ms ân hạn. Không có pipe, mỗi terminal như vậy sẽ giữ một thread và một descriptor cho tới khi job
  lạc đó chết.
- `posix_spawn_file_actions_addchdir_np` bị đánh dấu deprecated trong SDK macOS 26, thay bằng
  `posix_spawn_file_actions_addchdir`. glibc 2.43 vẫn chỉ có tên `_np`. Spike tìm cả hai.
- Trong Docker, mấy lần chạy đầu kết thúc với ba tiến trình con chưa được thu dọn. Ở đó JVM là PID 1, nên
  các tiến trình mồ côi thành con của nó và không ai thu dọn. Khi một shell là PID 1 thì chúng biến mất.
  Đây là hiện tượng riêng của container, và port thật không cần thu dọn tiến trình mồ côi.

## Phương án bị loại: pty4j

Tôi đo pty4j 0.14.0, bản mới nhất trên Maven Central (2026-10-02), bằng một probe dùng một lần chạy cùng
kịch bản shell. Probe đó không được commit. Để lặp lại, đặt sáu file jar dưới đây lên class path và điều
khiển một shell qua `PtyProcessBuilder`.

| | pty4j 0.14.0 | FFM |
|---|---|---|
| Giấy phép | EPL-1.0 | của ta |
| Jar thêm vào | pty4j 2.8 MB, jna 1.9 MB, jna-platform 1.4 MB, kotlin-stdlib 2.4.20 1.9 MB, slf4j-api, annotations: 8.1 MB | không có |
| File native | macOS: `libpty.dylib` và `pty4j-unix-spawn-helper` (universal, ký bởi Team ID 2ZEFAR8TH3, 2024-06-27); `libpty.so` cho 7 kiến trúc Linux và 2 kiến trúc FreeBSD; `winpty.dll`, `winpty-agent.exe`, `conpty.dll`, `OpenConsole.exe`, `win-helper.dll` cho 3 kiến trúc Windows. Jar giải nén ra 7.8 MB. | không có |
| JPMS | không có `module-info`, không có `Automatic-Module-Name` | `lotus.process`, chỉ `requires java.base` |
| Lần khởi động đầu, JVM nguội, macOS | 249 đến 506 ms | spawn 8.9 ms, 15.9 ms tới lệnh đầu tiên được echo |
| Lần khởi động thứ hai | 8.2 đến 8.8 ms | như lần đầu |
| File bỏ lại | một `$TMPDIR/pty4j-darwin-<ngẫu nhiên>/` mới chứa dylib và helper sau mỗi lần chạy | không có |
| Descriptor đang mở | 6 trước, 14 sau một phiên đã đóng stream (chưa lần ra) | 6 trước, 6 sau 103 phiên |
| Windows | chạy được ngay, với winpty và ConPTY | còn phải viết |

Lotuspad đã nhận `kotlin-stdlib` 2.2.21 và `slf4j-api` 2.0.17 qua AgentScope (`mvn dependency:tree` trên
`lotus-pad`). pty4j đòi 2.4.20 và 2.0.19, và Maven sẽ chọn một phiên bản của mỗi thư viện cho cả hai. Thiếu
`--enable-native-access`, JDK 25 in cảnh báo cho `System::load` của JNA. Cờ đó vô hại vì Lotuspad đã truyền
nó.

Các file native đã ký quan trọng nhất với task 7.2. Dưới hardened runtime, library validation của Apple từ
chối một dylib do team khác ký, trừ khi app có entitlement
`com.apple.security.cs.disable-library-validation`. Cách khác là ký lại các file của pty4j và trỏ pty4j tới
chúng. Tôi không thử cách nào, vì đường FFM không cần cả hai.

## Windows và Linux cần gì

**Linux.** Cần cùng code đó với các hằng số của Linux: `O_NOCTTY` 0x100, `O_CLOEXEC` 0x80000,
`TIOCSWINSZ` 0x5414, `POSIX_SPAWN_SETSID` 0x80 và `EAGAIN` 11. Spike dùng chúng trên aarch64. Theo tôi biết
chúng giống hệt trên x86-64. MIPS, PowerPC và SPARC khác, và Lotuspad không nhắm tới các kiến trúc đó.
Thread đọc coi `EIO` như end of file, vì Linux trả `EIO` khi không còn slave nào mở. Theo trí nhớ của tôi,
glibc thêm `POSIX_SPAWN_SETSID` ở 2.26, `addchdir_np` ở 2.29 và `addclosefrom_np` ở 2.34. Hãy kiểm tra
các phiên bản này trước khi 7.1 đặt mức tối thiểu. `addclosefrom_np` là tuỳ chọn, vì master được mở với
`O_CLOEXEC`. musl chưa được test, x86-64 cũng chưa. Chạy `PtySpikeTest` trong CI Linux của task 7.1 sẽ phủ
cả hai.

**Windows.** ConPTY, có trong `kernel32.dll` từ Windows 10 1809 (build 17763), tất cả qua FFM:

- `CreatePipe` hai lần. `CreatePseudoConsole(COORD size, input, output, 0, &hpc)` nhận `COORD` theo giá
  trị, điều FFM hỗ trợ.
- `InitializeProcThreadAttributeList` và `UpdateProcThreadAttribute` với
  `PROC_THREAD_ATTRIBUTE_PSEUDOCONSOLE`. Rồi `CreateProcessW` với `EXTENDED_STARTUPINFO_PRESENT`.
- `ResizePseudoConsole` để đổi kích thước. `WaitForSingleObject` và `GetExitCodeProcess` cho mã thoát.
  `Exit.Exited` nhận mọi `int`, vì mã thoát trên Windows là 32 bit.
- Một Job Object với `JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE` để dừng cả cây tiến trình. Windows không có
  process group hay `SIGHUP`.
- `CreateProcessW` nhận một dòng lệnh, không phải danh sách đối số. Việc đặt dấu ngoặc là một hàm thuần và
  nên có một property test khứ hồi theo quy tắc của `CommandLineToArgvW`.
- `ClosePseudoConsole` có thể chặn cho tới khi pipe output được đọc hết, nên thread đọc phải tiếp tục đọc
  trong lúc pseudo-console đóng.

pty4j 0.14.0 mang theo `conpty.dll` và `OpenConsole.exe` riêng, nên JetBrains không chỉ dựa vào
pseudo-console đi kèm Windows. Nếu bản có sẵn chạy không ổn, ta có thể nạp một `conpty.dll` như vậy qua FFM,
miễn là `CreatePseudoConsole` của nó cùng chữ ký. Đó là quyết định để sau. Chưa phần nào trong kế hoạch
Windows được test.

## Process port

`lotus.process` chỉ cần `java.base`. `lotus.agent` (cho 3.11) và `lotus.pad` (cho 4.9) đều có thể phụ
thuộc vào nó, điều không làm được nếu port nằm trong `lotus.pad`. Hiện chưa có gì phụ thuộc vào nó.

Các giá trị (FP, record và sealed type):

- `ProcessId`: tên mà bên gọi đặt cho một tiến trình, giống id phiên trong `AgentPort`. Model tạo nó, nên
  view không bao giờ giữ tay cầm tới một đối tượng sống.
- `Launch(command, directory, environment, io)` mô tả thứ cần chạy. `environment` chứa những biến được
  thêm vào hoặc thay thế trong môi trường của chính app. `environmentOver(inherited)` là phép gộp thuần.
- `Io` là `Terminal(WindowSize)` hoặc `Pipes()`. Pipe cho output của lệnh chạy nền dưới dạng chữ thường,
  không qua terminal. Pipe cũng chạy được trên Windows ngay bây giờ, qua `ProcessBuilder`, trước khi có
  ConPTY.
- `WindowSize(columns, rows)`, mỗi chiều từ 1 tới 65535, phạm vi của `winsize` trong kernel.
- `ProcessEvent` là `Started(id, pid)`, `Output(id, bytes)` hoặc `Ended(id, exit)`. Output là byte thô,
  nên VT parser của 4.7 nhận chúng đúng như khi tới. Một ký tự UTF-8 hay một escape sequence có thể bị
  chia ra hai sự kiện.
- `Exit` là `Exited(code)`, `Killed(signal)` hoặc `NotStarted(reason)`. `Exit.ofWaitStatus` giải mã một
  wait status của POSIX. Spike dùng hàm này.
- `OutputTail` giữ *n* byte cuối và đếm tổng số byte. `since(offset)` trả phần mà một bên đọc chưa thấy.
  3.11 cần nó để đưa cho agent "output từ lần cuối bạn xem".
- `ProcessState` là một tiến trình như app theo dõi nó. Pha của nó là `Starting`, `Running(pid)` hoặc
  `Ended(exit)`, và nó mang một `OutputTail`. `step(event)` gộp các sự kiện và ném lỗi khi một sự kiện phá
  vỡ giao thức.

Engine (OOP) là `ProcessPort`:

```java
void run(ProcessId id, Launch launch, Consumer<? super ProcessEvent> emit); // blocks until Ended
void write(ProcessId id, byte[] bytes) throws IOException;                    // a terminal's keys
void resize(ProcessId id, WindowSize size);
void stop(ProcessId id);                                                       // hang up, kill after a grace
List<Running> running();                                                       // the registry
```

`run` khớp với `Cmd.stream` giống như `AgentPort.run`:

```java
Cmd.stream(emit -> port.run(id, launch, e -> emit.accept(new Proc(e))), end -> new ProcDone(id, end))
```

`write`, `resize` và `stop` là các `Cmd.perform`. `running()` là sổ đăng ký mà panel terminal và các tool
lệnh chạy nền của agent dùng chung. `ProcessPort.NONE` không chạy gì cả.

### Các luật, mỗi luật là một property test trong `lotus-process/src/test/java/lotus/process/`

- Giao thức là `Started Output* Ended(Exited | Killed)`, hoặc chỉ `Ended(NotStarted)`. Gộp một dãy qua
  `ProcessState.step` không bao giờ ném lỗi khi dãy còn là tiền tố của một trong hai dạng đó, và ném lỗi
  ngay khi nó rời khỏi chúng. Kết quả là `ended()` đúng khi cả dãy khớp trọn vẹn. `Output` không bao giờ
  đổi pha.
- `OutputTail` luôn bị chặn (`bytes().length == min(capacity, total())`). Nó giữ một hậu tố của mọi thứ đã
  thêm vào. Cách chia khúc không quan trọng, nên `t.append(a).append(b)` bằng `t.append(a ++ b)`. Thêm
  mảng rỗng không đổi gì. `since` trả đúng hậu tố với mọi offset. Luật chia khúc quan trọng nhất ở đây, vì
  kernel cắt output ở bất cứ đâu nó muốn.
- `Exit.ofWaitStatus` giải mã mọi mã thoát từ 0 tới 255 và mọi tín hiệu từ 1 tới 126, có và không có bit
  core-dump. Nó từ chối một status "stopped".
- `Launch.environmentOver` là phép gộp ưu tiên bên phải. `Launch`, `WindowSize` và `ProcessId` từ chối
  input sai với thông báo nêu rõ input đó.
- Port có ba luật. Các sự kiện của một lần chạy gộp lại thành `ended()`. Một id nằm trong `running()` đúng
  trong khoảng giữa `Started` và `Ended` của nó. `stop` là idempotent và bỏ qua id không biết. Test kiểm
  tra chúng trên `NONE`, và bản cài đặt thật phải qua cùng các test đó.

## Rủi ro

- **Sai layout thì crash chứ không ném lỗi.** Một kích thước struct hay hằng số sai trong FFM làm hỏng bộ
  nhớ hoặc giết JVM. Spike cấp cho `posix_spawnattr_t` và `posix_spawn_file_actions_t` (kiểu mờ) mỗi cái
  1 KB, nhiều hơn hẳn struct của glibc hay con trỏ của macOS cần. Các hằng số cần một bảng cho mỗi hệ điều
  hành, được test trong CI trên từng hệ.
- **Windows chưa được chứng minh.** Xem ở trên. Phương án dự phòng là pty4j sau cùng port đó, chỉ trên
  Windows.
- **Output có thể làm ngập UI.** Một lệnh như `yes` ghi nhanh đúng bằng tốc độ thread đọc, tới 64 KB mỗi
  `Output` trong spike. `Loop` xếp mọi message được emit vào một `ConcurrentLinkedQueue` không giới hạn, nên
  4.8 phải gộp output đang chờ mỗi frame một lần, hoặc port phải giữ thread đọc lại cho tới khi khúc trước
  được lấy đi.
- **`poll` trên macOS cũ.** Mới chỉ test trên 27.2.1. Dự phòng là `select`, với giới hạn 1024 descriptor,
  hoặc `kqueue`.
- **Tiến trình lạc.** `stop` giết những con cháu nó thấy ở thời điểm đó. Một tiến trình double-fork giữa
  lúc chụp danh sách và lúc gửi tín hiệu sẽ thoát được. Trên Linux, một job đã disown vẫn chạy sau khi
  terminal của nó đóng.
- **Việc ký chưa được test.** FFM không thêm binary nào. Các entitlement của chính JVM lẽ ra đủ cho các
  stub downcall, nhưng chưa ai kiểm tra với một bản build đã ký và notarise (7.2).

## Chưa làm ở đây

- ConPTY: `Processes.local()` trên Windows trả lời mọi lần chạy bằng `NotStarted`.
- Đã làm từ đó: engine POSIX thành `PtyProcesses` (4.6b), pipe thành `PipeProcesses` (3.11), VT parser (4.7),
  lưới (4.8), panel terminal của Lotuspad (4.9) và task runner (4.12).
- Panel chưa cảnh báo khi thoát lúc còn terminal chạy, vẽ con trỏ như nhau dù có focus hay không, và
  "Open in Terminal" vẫn mở terminal của hệ thống.
