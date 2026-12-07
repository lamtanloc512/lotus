# 84. Mã nguồn của JDK, trong trình soạn thảo và trong panel thư mục

> Bản đọc tiếng Việt của [0084-jdk-sources.md](0084-jdk-sources.md). Sửa bản này thì sửa cả bản kia trong cùng một commit.

- **Ngày:** 2026-12-06
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Ba lỗi xuất hiện ở bản app đóng gói khi mở một project Java. Chạy Lotuspad từ Maven thì không gặp lỗi nào trong số đó.
  - **Không có definition.** Lần import đầu của jdtls dừng giữa chừng (một exception lúc cấu hình một module). Các module bị bỏ lại với `.project` có nature Maven mà không có nature Java. Mọi lần khởi động sau, jdtls thấy project đã import rồi và không cấu hình lại, nên mọi hover và definition trong project đều rỗng, lần mở app nào cũng vậy.
  - **Class của JDK bị decompile.** jdtls compile theo runtime mà app đóng gói kèm. Runtime này đã được rút gọn và không có `lib/src.zip`.
  - **Không có lối vào JDK.** Không có cách duyệt các package của JDK, cũng không đi tới một package từ dòng `package` hay `import` được.

## Quyết định

**Workspace jdtls import dở thì bỏ đi.** Trước khi chạy jdtls, `LspClients` hỏi `JdtlsData.halfImported(root)` có module nào, trong phạm vi ba tầng thư mục, mà `.project` thoả cả ba điều kiện sau không:

- do jdtls ghi (có filter `__CREATED_BY_JAVA_LANGUAGE_SERVER__`);
- có nature của Maven hoặc Gradle mà không có nature Java;
- module bên cạnh có `src/main/java` hoặc `src/test/java`.

Nếu có, thư mục dữ liệu jdtls của project bị xoá và project được import lại từ đầu. Bản tái hiện (đúng các `.project` và thư mục dữ liệu đó) trước khi sửa không có definition, sau khi sửa có cả definition lẫn hover.

**jdtls compile theo các JDK đầy đủ trên máy.** `Jdks.find` tìm ở những chỗ sau:

- `JAVA_HOME`;
- `/Library/Java/JavaVirtualMachines` và `~/Library/Java/JavaVirtualMachines`;
- SDKMAN, `~/.jdks`, `/usr/lib/jvm`;
- các thư mục JDK của Windows.

`Jdks.runtimes` giữ một JDK cho mỗi execution environment: JDK có `lib/src.zip` được ưu tiên hơn JDK không có, rồi đến bản mới nhất. Environment mới nhất được đánh dấu mặc định. `Jdks.with` đưa danh sách vào `settings.java.configuration.runtimes` của initialization options, trừ khi `servers.json` của người dùng đã có runtimes. Trước đây `IllegalArgumentException` mở ra là bản decompile, 551 ký tự; giờ là mã nguồn thật, 3.483 ký tự, có Javadoc.

**External Libraries.** Khi Java server báo sẵn sàng, Lotuspad hỏi nó về `java.lang.Object`. Phương thức mới của port, `LanguagePort.typeSource`, hỏi `workspace/symbol` bằng tên đầy đủ và giữ bản sao của kết quả khớp đúng. Địa chỉ jdtls trả về chứa JDK mà nó dùng để compile (`…?=project/%5C/…/jdk%5C/lib%5C/jrt-fs.jar…`); `JdkSources.home` đọc nó ra. `lib/src.zip` của JDK đó được mở chỉ đọc như một file system (`JdkSources.open`, mỗi JDK một lần) và giữ trong `Servers.State.jdk`. Trạng thái này là một trong:

- `Unknown`;
- `Asking`;
- `Found`;
- `None`.

Hỏi lỗi thì quay về `Unknown`, để lần báo sẵn sàng sau hỏi lại.

- Panel thư mục hiện nó sau project, dưới nhãn External Libraries, với tên `JDK 25.0.4`. Các thư mục của nó liệt kê và mở như thư mục của project (`Pad.Toggle`, `Pad.list`).
- Mở một file ở đó thì mã nguồn của kiểu tương ứng được lấy qua server (`Code.OpenJdkFile`, `typeSource`). Tab là bản sao thư viện chỉ đọc, trong đó hover và Go to Definition vẫn chạy. Không tab nào trỏ vào một đường dẫn trong file zip: `Pad.Open` một đường dẫn như vậy sẽ được đổi thành `OpenJdkFile`.
- Dòng của JDK không có màu git, không có menu chuột phải và không chọn nhiều được (đường dẫn của một file system khác không `relativize` được với project). Bộ theo dõi thư mục chỉ theo dõi thư mục trên đĩa.
- ⌘-click vào một package của dòng `package` hay `import` sẽ reveal thư mục đó. `JdkSources.packageAt` lấy các đoạn tới đoạn được click; đoạn tên kiểu của một import (viết hoa chữ đầu) thì vẫn đi Go to Definition. Thứ tự tìm:
  - trong project trước: thư mục của một file đã index mà đường dẫn kết thúc bằng đường dẫn của package, ưu tiên thư mục nằm ngay dưới `java`, `kotlin`, `scala` hoặc `groovy`;
  - rồi tới các module của JDK (`JdkSources.folder`).

  Việc reveal dùng `Menus.RevealInPanel`, giờ nhận cả đường dẫn trong mã nguồn JDK và mở luôn panel.
- Giữ phím ⌘ trên một package như vậy thì nó được gạch chân ngay, không hỏi server, vì server không có definition cho package (2026-12-07).

**Luật** (jqwik):

- `JdtlsDataTest`: một `.project` là import dở khi và chỉ khi jdtls ghi nó, nó có nature của công cụ build mà không có nature Java, và module của nó có mã nguồn.
- `JdksLawsTest`: mỗi environment một runtime, là JDK tốt nhất của environment đó, environment mới nhất là mặc định; runtimes của người dùng và mọi tuỳ chọn khác được giữ nguyên; không có JDK thì không thêm gì.
- `JdkSourcesLawsTest`:
  - dòng `package` cho prefix tới đoạn được click;
  - dòng import cho các đoạn package của nó, và không cho gì ở đoạn tên kiểu;
  - dòng loại khác không cho gì;
  - đường dẫn của một file mã nguồn là package và tên kiểu của nó;
  - địa chỉ của jdtls đọc ngược ra đúng thư mục JDK đã tạo ra nó.
- `ExternalLibrariesTest`, chạy headless, với một thư mục JDK và một `src.zip` do test tự tạo:
  - panel hiện JDK khi server sẵn sàng;
  - các thư mục của nó liệt kê được;
  - một file mở ra chỉ đọc, là mã nguồn của kiểu tương ứng;
  - ⌘-click vào một package được import thì reveal thư mục trong JDK, vào package của chính file thì reveal thư mục trong project;
  - ⌘-click vào tên kiểu được import thì vẫn hỏi definition;
  - giữ ⌘ trên một package được import thì nó được gạch chân ngay.
- `drawsThePanelWhenAskedTo` vẽ panel ở giao diện sáng và tối.

## Hệ quả

- JDK mà panel hiện là JDK jdtls dùng để compile project, không phải đoán từ file build.
- Một project bị import dở tự lành ở lần khởi động sau, đổi lại phải import lại toàn bộ, khoảng một phút với project lớn.
- Máy không có JDK, hoặc không có JDK nào có `lib/src.zip`, thì vẫn như cũ: class bị decompile và không có External Libraries.
- Các thư viện khác ngoài JDK (jar của Maven và Gradle) chưa hiện trong panel; class của chúng vẫn mở được bằng Go to Definition.
- Câu hỏi đầu tiên gửi jdtls có thể chờ tới 30 giây khi nó đang index một project lớn; câu hỏi chạy trong một command, ngoài UI thread.
