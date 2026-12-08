# 100. Jar của dự án Java dưới External Libraries

> Bản đọc tiếng Việt của [0100-jvm-libraries.md](0100-jvm-libraries.md). Sửa bản này thì sửa bản kia trong cùng commit.

- **Ngày:** 2026-12-08
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** External Libraries (ADR 0098) hiện thư viện của Go, Node, Cargo và Python. Với dự án Maven hay Gradle, nó chỉ hiện JDK. ADR 0098 để jar lại sau: mỗi jar cần mở mã nguồn của nó thành một file system, mà mã nguồn JDK mới chỉ làm được cho một archive.

## Quyết định

**Danh sách lấy từ đâu: server Java.** Một spike chạy jdtls được quản lý (1.64.0) trên chính repository này cho thấy:

- jdtls liệt kê `java.project.getAll` và `java.project.getClasspaths` trong các command của `executeCommandProvider`.
- `getAll` trả về 13 dự án module của reactor.
- `getClasspaths` với địa chỉ của một module và `{"scope":"test"}` trả lời trong vài mili giây khi server đã sẵn sàng. Với `lotus-pad` nó cho 93 mục: 80 jar trong `~/.m2` và 13 thư mục output của module cùng các module của reactor mà nó dùng (`target/classes`, `target/test-classes`). `modulepaths` rỗng.
- Địa chỉ của chính aggregator (`packaging pom`) trả về lỗi.

Vì vậy class path là của jdtls:

- Nó đã được phân giải: dependency trực tiếp lẫn gián tiếp, cho Maven, Gradle hay dự án thường như nhau.
- Lotuspad không phải chạy công cụ build nào.
- Nó khớp với nơi dòng JDK vốn đã lấy dữ liệu.

Không viết bộ đọc Maven (`mvn dependency:list`). Cái giá của nó: mỗi lần đọc phải khởi động một JVM, và chỉ dùng được cho Maven.

- `lsp.Classpaths` là hàm thuần. `projects` giữ lại, theo thứ tự, những địa chỉ của `getAll` là chính thư mục hoặc nằm trong thư mục. `entries` giữ mỗi đường dẫn của `classpaths` và `modulepaths` một lần. `union` nối các mục của các module, mỗi mục một lần, cái đầu tiên đứng trước.
- `LanguagePort.classpath(folder)` là lớp vỏ. `LspClients` hỏi server Java đang chạy cho thư mục đó, không bao giờ tự khởi động, và chỉ khi nó liệt kê cả hai command. Module mà server không trả lời được thì không có mục nào.
- **Mỗi dự án chỉ hiện thư viện của chính nó.** `classpath(folder)` chỉ giữ các dự án của server nằm trong thư mục đó, nên module của dự án khác, hay dự án vô hình của server, không bao giờ lẫn vào.

**Danh sách: các giá trị thuần.** `files.Libraries.jvm(classpath, caches, exists, folders)` cho một `Lib` mỗi archive khác nhau, theo thứ tự được nêu lần đầu. Một thư mục (output của module) không phải thư viện. Dòng thư viện mở jar mã nguồn của nó khi `exists` nói jar đó nằm cạnh jar chính, nếu không thì mở chính jar.

| Jar nằm ở đâu | Nhóm | Tên | Thiếu jar | Thiếu mã nguồn |
|---|---|---|---|---|
| Repository của Maven: `<group path>/<artifact>/<version>/<artifact>-<version>[-<classifier>].jar` | `Maven` | `group:artifact`, kèm `:classifier` đằng sau | `mvn dependency:resolve` | `mvn dependency:sources` |
| Cache của Gradle: `<group>/<artifact>/<version>/<hash>/<file>` | `Gradle` | `group:artifact` | `gradle dependencies` | không có; jar mã nguồn của nó nằm dưới một hash khác (`folders`) |
| nơi khác | `Jars` | tên tệp của nó | | |

- Phiên bản màu nhạt đứng sau tên, như các hệ sinh thái khác.
- Jar thiếu thì mờ đi kèm command của nó, như ADR 0098.
- Thư viện không có mã nguồn thì hiện các class của nó. Tooltip nêu command để tải mã nguồn; dòng không ghi gì thêm, để dự án chưa tải mã nguồn nào không thành một cột toàn gợi ý.
- Tất cả đều là trực tiếp: class path không cho biết cái nào là gián tiếp.
- `Libraries.localRepository` đọc `<localRepository>` trong `settings.xml` (`~` và `${user.home}`, bỏ qua chú thích). `Ecosystems.caches` lấy `maven.repo.local`, nếu không thì giá trị trên, nếu không nữa thì `~/.m2/repository`; và `$GRADLE_USER_HOME` hoặc `~/.gradle`, rồi `caches/modules-2/files-2.1`.

**Khi nào đọc.** `Tree.libraries(project, port)` chạy `Ecosystems.read(project, classpath)` trong một command:

- khi thư mục của dự án được liệt kê, như trước;
- khi một thư mục có `pom.xml`, `build.gradle(.kts)` hoặc `settings.gradle(.kts)` bên trong một dự án đang hiện được liệt kê (watcher liệt kê lại thư mục đang mở khi một tệp trong đó đổi);
- khi server Java lần đầu báo nó đã sẵn sàng.

Các dữ kiện về jar (jar có đó không, mã nguồn của nó có không) được hỏi lại ở mỗi lần đọc, khoảng hai lần kiểm tra tệp cho mỗi jar. Cùng danh sách hệ sinh thái và cùng danh sách jar thì cho cùng một instance danh sách, nên `Facts.libraries` giữ nguyên các dữ kiện của cây. Không có việc nào trong số này chạy trong view.

Chưa làm: module có `pom.xml` đổi khi thư mục của nó đang đóng sẽ được đọc lại ở lần liệt kê kế tiếp một thư mục có tệp build, hoặc lần sẵn sàng kế tiếp.

**Duyệt một jar: `files.Archives`.** Nó là dạng nhiều archive của `JdkSources.open`:

- Dòng của một thư viện liệt kê archive của nó: `Pad.list` hỏi `Archives.listed`, hàm này mở một `.jar` hoặc `.zip` trên ổ đĩa thành một zip file system chỉ đọc và liệt kê gốc của nó. Danh sách được giữ dưới đường dẫn của chính jar, nên trạng thái mở của dòng là của jar.
- Archive mở lười, khi dòng của nó được mở lần đầu. Tối đa 32 archive đang mở (một LRU), cái nào rơi ra thì bị đóng.
- Đường dẫn của một archive đã đóng trả về cùng mục đó của archive được mở lại (`Archives.live`, theo địa chỉ `jar:` của mục). Nhờ vậy một dòng thư mục hiện từ trước khi archive bị đóng vẫn liệt kê được.
- `src.zip` của JDK vẫn do `JdkSources` mở, một lần và không bao giờ đóng, vì dòng JDK nằm trong model.
- Các mục của một archive không được watcher theo dõi, không được nhìn vào để gộp package, và không báo cho server nào (`LspClients.language` không trả lời gì cho một đường dẫn ngoài ổ đĩa).

**Mở một tệp trong jar.** Một tab luôn nằm trên ổ đĩa:

- Mục `.java` hoặc `.class` nêu một kiểu (`Archives.type`: các đoạn của đường dẫn, phần `$…` của class lồng bị cắt). Nó mở qua `LanguagePort.typeSource`, như tệp của JDK (ADR 0084). jdtls đưa mã nguồn đã gắn hoặc nội dung class file của nó, được giữ thành một bản sao `Library` chỉ đọc, nên hover và định nghĩa dùng được trong đó.
- Mục nào khác (`META-INF/MANIFEST.MF`, một `.properties`), hoặc kiểu mà server không biết, được `LanguagePort.keepEntry` chép nguyên vào cùng kho (`~/.lotuspad/sources/jar/<jar>/<hash>/<name>`, `.class` giữ nguyên tên). Nó mở ở đó ở chế độ chỉ đọc. Vì vậy một `.class` không có mã nguồn mở thành `Pad.Tab.Other`.
- Đã thử một tab trên đường dẫn zip trước. Nó làm hỏng mã vốn coi đường dẫn của tab là nằm trên ổ đĩa (`relativize` của breadcrumb, tập có thứ tự của watcher), nên không làm theo hướng đó.

**Đã kiểm tra trên một bản build Gradle thật.** Một bản build gồm `settings.gradle` ở gốc và một subproject `app` (Gradle 9.2.0 theo properties của wrapper, guava 33.3.1-jre và slf4j-api 1.7.30), mở qua `LspClients` với jdtls 1.64.0 được quản lý và các setting Lotuspad gửi, được import mà không cần setting nào thêm trong khoảng 9 s. `getAll` và `getClasspaths` cho `app/bin/main` và 8 jar trong `~/.gradle/caches/modules-2/files-2.1`. `Ecosystems.read` biến chúng thành 8 thư viện trong `Gradle` (guava và 6 phụ thuộc của nó, slf4j-api), mỗi cái có `-sources.jar` nằm dưới một hash khác, trừ `listenablefuture`, jar rỗng, không có. Thư mục output không phải thư viện.

**Các dòng nằm ở đâu.** Mọi dòng của External Libraries (tiêu đề, một nhóm, dòng của chính một jar) bắt đầu phần thụt lề ở padding `DEFAULT` của kit, như dòng của một thư mục, và đặt khoảng cách biểu tượng sau mũi tên chứ không trước nó. Đường kẻ mảnh dưới một dòng bắt đầu cách mép cấp của nó 7 px, nên nó đè lên giữa mũi tên 14 px ở dòng trên, ở mọi độ sâu, dưới một jar cũng như dưới một thư mục (`JvmLibraryShelfTest.theGuidesUnderAJarsFoldersRunFromTheirParentsChevronAsUnderAnyFolder`). Dòng JDK nằm dưới dự án đang mở đầu tiên có một module build JVM (`PadView.javaProject`), nếu không có thì dưới dự án đang làm việc, nên một dự án Go mở cạnh một dự án Maven không hiện JDK.

**Chi phí.** Các dòng là của kệ (ADR 0098): một nhóm hiện tối đa `PadView.FOLDER_ROWS` thư viện, và các mục của một jar chỉ được liệt kê khi mở. `TreeBench --jars 300` (một dự án Maven mà server cho 300 jar, nhóm `Maven` mở, 304 dòng) tốn bằng `--crates 300`, trên nhánh này cũng như trước nó. Các vòng đã ấm trên một máy Mac Apple Silicon: khung dựng lại mọi dòng 2,9 đến 3,5 ms (crates: 3,1 đến 3,6 ms ở đây, 3,2 đến 3,6 ms trước đó), khung giữ nguyên dòng 0,83 đến 0,97 ms (crates 0,85 đến 0,93, trước đó 0,91 đến 0,93), `rows()` 12 đến 14 µs (crates 10 đến 12, trước đó 12 đến 13).

Luật trong `JvmLibrariesLawsTest`:

- mỗi jar khác nhau của class path là một thư viện, còn một thư mục thì không;
- một jar Maven là `group:artifact` (cùng classifier của nó) ở phiên bản của nó, trong `Maven`;
- jar mã nguồn được mở khi nó có đó, không thì mở jar, và gợi ý là command cho thứ còn thiếu;
- một jar Gradle tìm thấy mã nguồn của nó dưới một hash khác;
- toạ độ khác nhau là thư viện khác nhau;
- class path nào cũng cho một câu trả lời.

Luật trong `ArchivesLawsTest`:

- một mã nguồn hoặc một class (lồng hay không) là package và kiểu của nó;
- tệp khác, `package-info`, `module-info` và `META-INF` không chứa kiểu nào;
- một archive được gọi chỉ bằng tên tệp của nó, không phân biệt hoa thường.

Ví dụ: đường dẫn của một archive đã đóng đọc lại được; nhiều nhất `KEPT` archive còn mở.

Luật trong `ClasspathsLawsTest`:

- các dự án nằm trong thư mục được giữ theo thứ tự, còn dự án nằm cạnh (`/work/app-x`) và ở nơi khác thì không;
- các mục là mỗi đường dẫn một lần, theo thứ tự;
- phép hợp giữ mỗi mục một lần;
- văn bản nào cũng cho một câu trả lời.

`JvmLibraryShelfTest` headless, trên một dự án Maven với `~/.m2` giả và một port trả lời class path:

- nhóm Maven liệt kê gson, slf4j và một junit thiếu, không có thư mục module nào;
- chỉ dự án đang làm việc có thư viện;
- dòng của gson chỉ mở jar mã nguồn của nó khi được bấm;
- `Gson.java` mở qua server, chỉ đọc;
- `MANIFEST.MF` và `Logger.class` mở thành bản sao chỉ đọc, và mở một cái hai lần chỉ cho một tab;
- liệt kê thư mục của dự án thì hỏi lại class path.

Ảnh từ `drawsThePanelWhenAskedTo`.
