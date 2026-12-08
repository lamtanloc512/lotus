# Đóng góp cho Lotus và Lotuspad

> Bản tiếng Anh: [CONTRIBUTING.md](CONTRIBUTING.md).

Cảm ơn bạn đã giúp. Báo lỗi, ý tưởng, tài liệu và code đều được chào đón.

## Báo lỗi

Mở một issue, kèm theo:

- bạn đã làm gì, bạn mong đợi gì, và điều gì đã xảy ra;
- nền tảng của bạn (macOS, Windows hay Linux, và loại CPU), và phiên bản hoặc commit của Lotuspad;
- log của Lotuspad nếu nó không mở được: `~/Library/Logs/Lotuspad.log` trên macOS,
  `~/.local/state/lotuspad/lotuspad.log` với bản AppImage, hoặc terminal mà bạn đã chạy nó.

## Build và chạy test

Cần JDK 25 và Maven 3.9. Trên Linux, Skia cần thêm `libegl1`.

```bash
mvn -q verify
```

Lệnh này chạy mọi unit test, property test và test giao diện không cửa sổ. Các test khởi động language server thật
sẽ được bỏ qua khi máy không có server đó, hoặc luôn bỏ qua với `-Dlotus.skipRealServers=true`. Chạy test của một
module bằng `-pl`:

```bash
mvn -q -pl lotus-core -am verify
```

Một thay đổi về những gì được vẽ chỉ xong khi bạn đã nhìn tận mắt. Hãy vẽ ảnh không cần cửa sổ (xem
[tham quan framework](docs/guide/framework.vi.md)) hoặc chạy Lotuspad (xem [README](README.vi.md#cài-đặt)), rồi xem
kết quả.

## Code được viết thế nào

Các quy tắc nằm trong [`CLAUDE.md`](CLAUDE.vi.md) và trong các skill thiết kế ở [`.claude/skills`](.claude/skills).
Tóm tắt:

1. **Java 25, không dùng tính năng preview.** Mỗi module Maven là một module JPMS.
2. **Lõi hàm, vỏ hướng đối tượng.** `update`, `view`, dàn trang và diff là hàm thuần trên record bất biến và sealed
   type. Tài nguyên native và vòng lặp sự kiện là đối tượng có thể đóng. Hiệu ứng là giá trị `Cmd`.
3. **Mỗi luật có một property test** (jqwik), và code lõi không được merge nếu thiếu test. Hãy ưu tiên test không
   cửa sổ (`Headless`) gõ phím và click, hơn là test gọi phương thức private.
4. **Chọn mô hình trước.** Một kiểu, module hay API mới bắt đầu bằng skill `paradigm-choice`. Sau đó theo skill hợp
   với việc đang làm (`ui-architecture`, `java-api-design`, `java-types-generics`, `java-errors-concurrency`,
   `fp-in-java`, `fp-algebraic-design`, `performance`), và chạy checklist của nó khi review.
5. **Tài liệu song ngữ.** `README.md`, `CLAUDE.md`, `CONTRIBUTING.md`, các file `SKILL.md` và `docs/**/*.md` viết bằng
   tiếng Anh, và mỗi file có bản tiếng Việt nằm cạnh (`*.vi.md`). Sửa cả hai trong cùng một commit. Nếu bạn không
   viết được tiếng Việt, hãy ghi rõ trong pull request, và người duy trì sẽ bổ sung bản dịch.

## Gửi thay đổi

1. Fork repository và tạo nhánh từ `main` mới nhất.
2. Mỗi pull request chỉ một chủ đề, có test và tài liệu đi kèm trong cùng thay đổi.
3. Chạy `mvn -q spotless:apply` (Java được định dạng bằng google-java-format 2.0.0) và `mvn -q verify` trước khi push.
4. Mô tả những gì đã đổi và vì sao. Kèm ảnh chụp cho mọi thứ nhìn thấy được.

Khi gửi đóng góp, bạn đồng ý rằng nó được cấp phép theo [Apache License 2.0](LICENSE), như phần còn lại của dự án.

## Phát hành

Người duy trì đẩy một tag `vX.Y.Z` (có hậu tố, như `v0.2.0-rc.1`, cho bản pre-release);
[workflow release](.github/workflows/release.yml) chạy test, build mọi gói, ký và notarize app macOS, rồi phát hành.
Trước khi gắn tag, mọi số phiên bản tăng một so với bản phát hành trước: `pom.xml` gốc và của mọi module,
`build-app.sh`, `app-image.sh`, `Lotuspad.iss` và các file README trong gói.

App macOS chỉ được ký trong job `sign-macos`, job duy nhất đọc các secret ký. Chúng nằm trong một GitHub environment
tên `release` (Settings › Environments), nên chỉ cho tag `v*` và `main` dùng:

| Secret | Chứa gì |
|---|---|
| `MACOS_CERTIFICATE_P12` | chứng chỉ "Developer ID Application" kèm khoá riêng, xuất từ Keychain Access thành `.p12`, rồi mã hoá base64 (`base64 -i cert.p12 \| pbcopy`) |
| `MACOS_CERTIFICATE_PASSWORD` | mật khẩu đặt khi xuất `.p12` |
| `NOTARY_API_KEY_P8` | một App Store Connect API key (Users and Access › Integrations › Team Keys, vai trò Developer), file `.p8` nguyên dạng hoặc mã hoá base64 |
| `NOTARY_API_KEY_ID` | ID của key đó |
| `NOTARY_API_ISSUER_ID` | issuer ID hiện phía trên danh sách key |

Job chỉ ký bằng Developer ID của team `MQT3MB6VWY`. Nó ký app từ trong ra ngoài với hardened runtime (`sign-app.sh`,
cả thư viện native trong các jar, rồi làm lại AOT cache vì jar đã đổi), gửi app cho dịch vụ notary của Apple, gắn
ticket (staple) và kiểm bằng `spctl`. Không có secret thì app macOS được phát hành chưa ký, kèm cảnh báo trên lần chạy.

Máy Mac arm64 của GitHub thường quá bận để nhận job: job chờ máy sẽ bị huỷ sau 15 phút ("not acquired by Runner of type
hosted"). Vì vậy bản build và bước ký macOS arm64 chạy trên runner mà biến `MACOS_ARM64_RUNNER` của repo chỉ định
(Settings › Secrets and variables › Actions › Variables): một máy Mac của người duy trì đăng ký làm self-hosted runner
với nhãn đó; không có biến thì chạy trên `macos-15` của GitHub. Cài trên một máy Mac Apple Silicon có command line
tools của Xcode, Maven và Rust:

```bash
mkdir ~/actions-runner && cd ~/actions-runner
curl -sSfL -o runner.tar.gz https://github.com/actions/runner/releases/download/v<version>/actions-runner-osx-arm64-<version>.tar.gz
tar xzf runner.tar.gz
./config.sh --url https://github.com/<owner>/lotus-ui --token "$(gh api -X POST repos/<owner>/lotus-ui/actions/runners/registration-token -q .token)" \
  --name "$(hostname -s)" --labels lotus-mac-arm64 --unattended
echo "MAVEN_OPTS=-Dmaven.repo.local=$HOME/actions-runner/_m2" >> .env  # kho Maven riêng của runner
./svc.sh install && ./svc.sh start                                        # một launch agent, trong phiên đang đăng nhập
gh variable set MACOS_ARM64_RUNNER --body lotus-mac-arm64
```

Chạy `config.sh` từ một shell có `PATH` tìm được `mvn` và `cargo`: runner giữ `PATH` đó (`.path`). Máy Mac phải bật và
đang đăng nhập trong lúc build bản phát hành, vì bước build mở app một lần để tạo AOT cache. Self-hosted runner trên repo
public sẽ chạy mọi thứ workflow gửi tới, nên chỉ `release.yml` dùng nó (tag do người duy trì đẩy, hoặc chạy tay), và các
lần chạy từ fork phải chờ người duy trì duyệt (Settings › Actions › General: "Require approval for all outside
collaborators"). Job để máy Mac như lúc đầu: không dùng cache `~/.m2` của GitHub, có kho Maven riêng, và danh sách
keychain của người dùng được trả lại sau khi ký.
