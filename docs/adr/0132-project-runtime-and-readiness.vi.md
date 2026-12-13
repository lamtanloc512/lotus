# 132. Mỗi project một JDK, và dấu đỏ khi project chưa sẵn sàng

> Bản tiếng Anh: [0132-project-runtime-and-readiness.md](0132-project-runtime-and-readiness.md). Giữ hai bản đồng bộ trong cùng một commit.

- **Ngày:** 2026-12-13
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Lotus Studio build mọi project bằng những gì máy có sẵn: Java server nhận
  `JAVA_HOME` của chính Studio và coi JDK mới nhất là mặc định, còn terminal nhận `JAVA_HOME` của
  login shell. Một project cần JDK 17 trên máy mặc định là 25 (hoặc ngược lại) không build được, và
  không có gì báo lý do. Panel đã biết những thư viện chưa cài (ADR 0098, 0100), nhưng chỉ như các
  dòng mờ dưới External Libraries.

## Quyết định

**Project chỉ định JDK của nó bằng `java.home`.** Một setting theo project (Settings › Languages &
Tools › Java › JDK), lưu trong `.lotuspad/settings.json` của thư mục; để trống nghĩa là `JAVA_HOME`
của login shell, nếu không có thì JDK mới nhất tìm thấy. Nó là `JAVA_HOME` của terminal và task của
project, trừ khi `terminal.env` đặt một giá trị khác, và một `JAVA_HOME` do setup thêm vào sẽ đặt
`bin` của nó lên đầu `PATH` (`Shells.environment`). Java server đọc nó từ cùng file khi khởi động và
đưa cho jdtls JDK đó làm runtime của môi trường tương ứng và làm mặc định
(`Jdks.runtimes(jdks, preferred)`); chọn một JDK sẽ ghi file (`WriteProjectSetting`,
`SettingsJson.with`) và khởi động lại các server.

**Thư mục cần gì là một luật thuần.** `domain.files.Runtimes` giữ các JDK tìm thấy (bằng
`Jdks.find`, giữ 15 giây), JDK dự phòng, release mà mỗi thư mục build yêu cầu (`JavaVersions`:
`maven.compiler.release`, `.source`, `.target`, `java.version`, `<release>` của compiler; với Gradle
là `JavaLanguageVersion.of`, `jvmToolchain`, `sourceCompatibility`, `targetCompatibility`,
`jvmTarget`), và `java.home` đã chọn được phân giải qua symlink. Nó nằm trong `Facts` của thư mục và
được reaction `RuntimesFollowFolder` đọc lại khi thư mục mở, module thay đổi, một file build thay
đổi hoặc `java.home` thay đổi. `domain.runtime.Readiness.needs` kết hợp nó với thư viện: mỗi lệnh
cài đặt của các thư viện chưa cài trong một project là một nhu cầu (lệnh đó là cách sửa), rồi một
nhu cầu khi JDK đang dùng cũ hơn release cao nhất được yêu cầu, hoặc JDK đã chọn không còn đó, hoặc
không tìm thấy JDK nào.

**Dấu màu đỏ, ở hai chỗ.** Khi thư mục còn cần gì đó, thanh trạng thái hiện chấm đỏ và "Not ready",
thanh tiêu đề của panel thư mục cũng vậy; ngược lại, thanh trạng thái của project Java hiện JDK nó
đang dùng. Cả hai mở cùng một menu (`ContextMenu.Readiness`): các nhu cầu, mỗi cái chạy cách sửa
trong một tab terminal ở thư mục project của nó (`RuntimeMessage.Fix`), rồi các JDK, mới nhất trước,
cái đang dùng được đánh dấu và cái quá cũ được ghi rõ, rồi file settings của project.

## Hệ quả

- Project build bằng JDK nó yêu cầu trong terminal của Studio và trong Java server mà không đụng
  tới shell của người dùng.
- Một build mà release chỉ đến từ parent POM ngoài thư mục, từ một tham chiếu property hoặc từ file
  toolchains thì Studio không thấy yêu cầu gì; dấu không hiện cho nó.
- Java server khởi động lại sau mỗi lần chọn, cùng với các server khác.
- Luật: `JavaVersionsLawsTest`, `ReadinessLawsTest`, `RuntimeHandlerTest`, `JdksLawsTest` (JDK ưu
  tiên là mặc định duy nhất), `SettingsJsonLawsTest` (đặt một key giữ nguyên các key khác),
  `ShellsTest` (`JAVA_HOME` được thêm vào đứng đầu `PATH`).
