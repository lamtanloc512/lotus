# 146. Mỗi file chưa được theo dõi là một mục trong status của git

> Bản tiếng Anh: [0146-every-untracked-file-is-an-entry.md](0146-every-untracked-file-is-an-entry.md). Giữ hai bản đồng bộ trong cùng một commit.

- **Ngày:** 2026-12-14
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** `git status` gọi một thư mục chưa được theo dõi là một mục (`? artifacts/`), nên
  trang Git hiện `artifacts` thành một dòng với icon của file: không mở ra được, và các file bên trong
  chỉ stage hay discard được cùng một lúc. Review (ADR 0136) bỏ qua các thư mục như vậy.

## Quyết định

**`Git.Args.STATUS` và `STATUS_WITH_IGNORED` đọc với `--untracked-files=all`**: mỗi file chưa được
theo dõi là một mục `Untracked` riêng, kể cả file nằm trong một thư mục chưa được theo dõi, nên trang
Git liệt kê từng file (nhóm theo thư mục ở chế độ cây), stage và discard từng file, và tô màu các thư
mục chứa chúng. Thư mục bị ignore vẫn là một mục (`--ignored=matching`), nên `node_modules` mà
`.gitignore` nêu tên vẫn không bị duyệt.

## Hệ quả

- Một thư mục chưa được theo dõi mà `.gitignore` không nêu tên sẽ bị duyệt ở mỗi lần đọc status, như
  các git client khác; status được đọc ngoài luồng UI, và danh sách của trang Git chỉ vẽ phần đang thấy.
- Review trên các thay đổi của git (ADR 0136) giờ có cả các file trong thư mục chưa được theo dõi.
- Luật: `GitCliTest.anUntrackedFolderListsEachFileItHoldsAndAnIgnoredOneStaysOneEntry`.
- Thay đổi của một file chưa được theo dõi là mọi dòng được thêm (`Git.Args.untrackedDiff`, `git diff
  --no-index` với `/dev/null`, đọc khi `git diff` của working tree hay của HEAD không cho gì với một
  đường dẫn mà `Git.Args.untracked` liệt kê), nên hộp thoại diff hiện nội dung file mới thay vì "No
  changes"; hunk cả-file của file mới không có Stage Hunk hay Discard riêng, nút Stage File và Discard
  File của hộp thoại làm việc đó.
