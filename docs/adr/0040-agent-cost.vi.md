# 40. Chi phí agent

> Bản tiếng Anh cho agent: [0040-agent-cost.md](0040-agent-cost.md).

- **Ngày:** 2026-12-04
- **Trạng thái:** Đã chấp nhận
- **Bối cảnh:** Xem [`agentscope-harness.vi.md`](../research/agentscope-harness.vi.md)

## Quyết định

backend AgentScope được đo bằng chi phí request của nó: `TokenBench` (chỉ chạy khi bật `-Dlotus.tokenBench=true`) chạy một phiên theo kịch bản với một server giả của API Anthropic và ghi kích thước từng request, lượng cache đọc và ghi, lượng input tính tiền vào `target/token-bench.md`. request của mọi model được cache theo cách nhà cung cấp yêu cầu (`Caching`: dấu cache cho Anthropic, OpenRouter và Claude sau gateway, `prompt_cache_key` cho API của chính OpenAI, không ghi gì cho nhà cung cấp tự cache; luật trong `CachingLawsTest`); mọi tool của ta trả text thô (`converter = PlainText.class`; `Agents.PLAIN` liệt kê chúng, nên chỉ kết quả của tool khác mới được bỏ dấu nháy); file hướng dẫn được cắt sau một dòng trọn vẹn, kèm ghi chú phần còn lại nằm ở đâu (`Cut`, `Agents.MAX_RULES` 32.000 ký tự, file trong thư mục con 16.000; luật trong `CutLawsTest`), `read_file` trả tối đa 50.000 ký tự và nói chỗ đọc tiếp, `grep_files` dừng ở 200 kết quả hoặc 20.000 ký tự và có báo. Đo trên kịch bản: trước tính tiền 310.607 token input, sau 66.937. Agent chạy trên `HarnessAgent` của AgentScope ([0052](0052-harness-agent.vi.md)). Một sub-agent có thể chạy trên model rẻ hơn model của phiên (`model:` trong file agent của nó, [0033](0033-sub-agents.vi.md)), và chi phí của nó là của riêng nó: `Usage` của các lời gọi của nó đến bên trong `Within`, nên được tính vào usage của `Session.SubAgent` của nó và không bao giờ vào của phiên, và `SubAgentsView` hiện context và số token đã viết của mỗi sub-agent cạnh model của nó (`SubAgentsView.spent`; luật trong `SubAgentsViewLawsTest`). Usage được hiện bằng token như backend báo, không bịa ra giá ([0031](0031-context-usage.vi.md)).
