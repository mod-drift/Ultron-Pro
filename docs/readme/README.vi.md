<!-- translated-from: README.md @ 95cf18d43425 -->

<div align="center">

<img src="../media/logo.svg" alt="ULTRON-PRO Logo" width="112" height="112" />

# ULTRON-PRO

**Trợ lý AI cá nhân tự chủ cho Android**

</div>

ULTRON-PRO điều khiển ứng dụng trên màn hình ảo chạy nền, đọc và ghi dữ liệu điện thoại, duyệt web, chạy công cụ Linux, xử lý cuộc gọi và kết nối với máy tính qua CLI hoặc MCP. Các bước nhạy cảm luôn cần sự phê duyệt của bạn.

## Tổng quan

ULTRON-PRO là trợ lý AI cá nhân tự chủ cho Android. Nó điều khiển ứng dụng, dùng dữ liệu điện thoại, duyệt web, chạy công cụ Linux, xử lý cuộc gọi và kết nối với máy tính.

## Cách hoạt động

Mọi yêu cầu đi qua một quy trình tác vụ thống nhất: FrontDesk định tuyến trò chuyện và cuộc gọi thoại, TaskCenter xếp hàng các lượt chạy, AgentLoop gọi mô hình và thực thi công cụ được bảo vệ, Outbox giao kết quả đáng tin cậy.

## Tính năng

Tính năng gồm điều khiển điện thoại chạy nền, truy cập trực tiếp dữ liệu điện thoại, trình duyệt tích hợp, hộp cát Linux, viên nang nổi, cuộc gọi thoại và AI, ứng dụng nhỏ, bộ nhớ và kỹ năng, tác vụ theo lịch, kênh nhắn tin, tóm tắt thông báo, nhóm mô hình và xuất dữ liệu.

## Kiến trúc

Kho mã chia thành core (lõi Kotlin thuần), app (máy chủ Android), companions (CLI, trình kết nối Feishu, Tailscale và relay tự lưu trữ), plugins, eval, tools và docs.

## Truy cập từ xa và thành phần đi kèm

Dùng CLI Python và Agent Skill, kết nối MCP qua USB, Wi-Fi/LAN, Tailscale hoặc relay Go tự lưu trữ, và dùng trình kết nối Feishu.

## An toàn và xác minh

Chế độ Hỏi sẽ xác nhận các bước rủi ro. Chế độ Tự chủ bỏ qua lời nhắc thường lệ, nhưng thanh toán, cuộc gọi, gửi ra ngoài, xóa, gỡ cài đặt, dữ liệu nhạy cảm và thay đổi quyền luôn cần phê duyệt. Câu trả lời cuối được xác minh nguồn.

## Yêu cầu

Trò chuyện, web và tệp cần Android 10 trở lên; điều khiển điện thoại cần Android 12 trở lên (khuyến nghị 14 trở lên); hộp cát Linux và nhận dạng giọng nói ngoại tuyến cần arm64-v8a; mô hình phải hỗ trợ gọi công cụ.

## Xây dựng và kiểm thử

Cần JDK 17, Android SDK Platform 36 và Build Tools 35.0.0. Chạy kiểm thử core, kiểm thử app, bản dựng gỡ lỗi và tools/check.sh. Quy trình ký phát hành có trong docs/dev/release.md.

## Thiết kế và bản sắc

Thiết kế dùng bề mặt đen hắc diện thạch và than chì với điểm nhấn xanh lam điện. Mã ứng dụng là com.ultronpro.app; bản cài đặt cũ không thể nâng cấp tại chỗ.

## Kiến thức tích hợp và nhà cung cấp mô hình

Các danh sách bên dưới do ./gradlew updateReadme tạo từ mã nguồn. Ứng dụng có kiến thức về ứng dụng, trang web và kỹ năng, hỗ trợ nhiều nhà cung cấp đặt trước và điểm cuối tùy chỉnh tương thích OpenAI, Anthropic, Gemini và OpenAI Responses.

## Tài liệu

Hướng dẫn người dùng và tài liệu phát triển nằm trong docs/, gồm kiến trúc, tính năng, MCP, CLI và phát hành.

## Giấy phép và ghi công

Dự án dùng Giấy phép Apache 2.0. Giữ lại LICENSE, NOTICE, licenses/THIRD_PARTY_NOTICES.md và thông báo của các thành phần đi kèm.
