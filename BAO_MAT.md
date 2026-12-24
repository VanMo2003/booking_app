# Bảo mật và toàn vẹn dữ liệu của backend

Tài liệu này tóm tắt những gì backend `booking_app_be` làm để chống lạm dụng, viết để dùng khi trình bày đồ án.
Chi tiết kỹ thuật (tên lớp, mã lỗi, test) nằm ở `CLAUDE.md`; mỗi mục dưới đây đều có test đơn vị và phần lớn có
test âm tính trong thư mục 08 của bộ Postman.

## 1. Xác thực

| Biện pháp | Chống lại |
|---|---|
| JWT HS512, khoá ký ≥ 64 byte; khoá từng bị lộ trong repo bị báo lỗi mỗi lần khởi động | Giả mạo token |
| Chỉ **access token** (10 giờ) mở được API; refresh token (7 ngày) chỉ dùng ở `/auth/refreshToken` | Refresh token lộ ra bị dùng như token thường cả tuần |
| Đăng xuất thu hồi `jti` tới hết hạn của refresh token | Dùng lại token sau khi đăng xuất |
| Đổi mật khẩu phải nhập **mật khẩu hiện tại** (sai quá 5 lần/giờ bị chặn) và **kết thúc mọi phiên cũ** | Ai cầm được phiên (điện thoại mở khoá, token bị lấy) chiếm hẳn tài khoản |
| Mật khẩu ≥ 8 ký tự, không trùng tên đăng nhập, không nằm trong danh sách hay bị đoán; lưu bằng bcrypt | Đoán mật khẩu |
| Đăng nhập sai bị giới hạn theo tài khoản (5) và theo địa chỉ (20) mỗi 15 phút; tên không tồn tại vẫn chạy bcrypt | Dò mật khẩu; dò tên đăng nhập qua thời gian phản hồi |
| Quản trị viên **khoá tài khoản** có hiệu lực ngay: đăng nhập, làm mới token, mọi API, socket chat | Tài khoản bị khoá vẫn dùng tiếp bằng token cũ |
| Xoá nhân viên thì khoá luôn tài khoản đăng nhập của họ | Nhân viên đã nghỉ vẫn đăng nhập được |

## 2. Phân quyền theo chuỗi → cơ sở → nhân viên

Mọi kiểm tra quyền sở hữu nằm ở `AccessGuard`, gọi từ tầng service (không chỉ ở controller):

- Chủ khách sạn chỉ thấy chuỗi của mình; quản lý chỉ cơ sở được giao; nhân viên chỉ cơ sở của mình.
- **Quản trị viên chỉ duyệt**: đọc mọi thứ nhưng không tạo/sửa phòng, dịch vụ, nhân viên, bảng lương, đơn đặt, mục
  tiêu doanh thu, thông tin cơ sở.
- Khách chỉ đọc/sửa **hồ sơ của mình**, đơn của mình, đánh giá của mình.
- Nhân viên xem danh sách đồng nghiệp nhưng **không thấy lương của người khác**.
- Nhân viên cơ sở chỉ xem lịch sử đặt phòng của khách **tại các cơ sở mình được xem**, không phải toàn bộ.
- Gắn phòng, dịch vụ, tiện nghi vào đơn/phòng: phải **cùng cơ sở**.

## 3. Tiền và đơn đặt

| Biện pháp | Chống lại |
|---|---|
| Tổng tiền đơn của khách do **server tính** (giá phòng × số đêm + dịch vụ), trạng thái luôn "chờ xác nhận" | Khách tự đặt giá 1 đồng, tự tạo đơn "đã hoàn tất" |
| VNPay thu đúng tổng của đơn; callback chỉ ghi "đã trả" khi số tiền ký khớp tổng đơn | Tạo link thanh toán số tiền tuỳ ý |
| Đơn đã trả thì callback không đổi gì nữa | Phát lại callback cũ để biến đơn đã trả thành chưa trả |
| Khách không tự ghi "đã thanh toán" cho đơn của mình | Ghi nhận khoản tiền không có thật |
| Chỉ chủ đơn hoặc cơ sở mới tạo link VNPay | Người lạ kéo dài hạn thanh toán để giữ phòng của người khác |
| Sửa đơn: đổi ngày/phòng được kiểm tra trùng lịch; trạng thái chỉ đổi qua nút Xác nhận/Huỷ/Hoàn tất | Trùng phòng; huỷ không ghi lại ai huỷ, khi nào |
| Khoá dòng phòng (`SELECT ... FOR UPDATE`) trước khi kiểm tra phòng trống | Hai người đặt cùng một phòng cùng lúc đều thành công |
| Cơ sở tạm ngừng không nhận đơn của khách | Đặt vào cơ sở đã đóng |
| Giá, tổng tiền, lương không được âm; số lượng ≥ 1 | Doanh thu âm làm sai báo cáo |
| Không xoá được cơ sở/phòng/dịch vụ đã có đơn, nhân viên đã có phiếu lương (gợi ý tạm ngừng/bảo trì) | Xoá mất lịch sử doanh thu và chi phí lương |
| Mỗi nhân viên một phiếu lương mỗi tháng; mỗi cơ sở không trùng số phòng | Chi phí lương bị đếm hai lần; trợ lý AI đặt nhầm phòng |

## 4. Chống lạm dụng tài nguyên

- Khách tự đặt: tối đa 30 đêm/đơn, đặt trước tối đa 365 ngày, tối đa **5 đơn chờ xác nhận** và **5 đơn tour chờ
  xác nhận** - đơn trả tiền mặt không có hạn, nên không giới hạn thì một tài khoản giữ được mọi phòng.
- Đăng ký ẩn danh: 30 khách và 10 chủ khách sạn mỗi giờ mỗi địa chỉ.
- Chat: 30 tin/phút mỗi tài khoản (mỗi tin đẩy thông báo cho cả đội ngũ và có thể gọi AI).
- AI: giới hạn số lần gọi theo tài khoản/địa chỉ/cơ sở; mọi câu hỏi giới hạn độ dài.
- Thiết bị nhận thông báo: tối đa 10 mỗi tài khoản.
- Phân trang: tối đa 100 dòng mỗi trang.

## 5. Dữ liệu vào và lỗi trả ra

- Ảnh tải lên: tên file do server sinh ngẫu nhiên, định dạng xác định từ nội dung (JPEG/PNG/WEBP/GIF), không ghi
  ra ngoài thư mục ảnh - chống ghi đè file hệ thống và tải lên trang HTML.
- Trường ảnh chỉ nhận ảnh đã tải lên (`/uploads/...`) hoặc địa chỉ http(s) - không nhận `javascript:`, `file:`
  hay `data:` dài hàng megabyte.
- Ngày của đánh giá do server ghi, khách không tự đặt được để đẩy đánh giá vào kỳ báo cáo khác.
- Token thiếu hoặc hỏng chỉ là "không hợp lệ" (401), không làm máy chủ lỗi.
- Lỗi không mong muốn trả về một mã tra cứu, nguyên nhân chỉ ghi vào log - không lộ câu SQL hay đường dẫn máy chủ.
- Vi phạm ràng buộc dữ liệu trả 409 thay vì 500.
- Gắn phòng hay dịch vụ trực tiếp vào đơn (`/bookingRooms`, `/bookingServices`) theo đúng luật của đặt phòng:
  khoá phòng rồi mới kiểm tra trùng lịch, không nhận phòng bảo trì, không sửa đơn đã huỷ/hoàn tất - trước đó
  đường này đặt trùng được một phòng đã có khách.
- Phiếu lương đã trả không sửa được số tiền, tháng hay trạng thái; khách không tự huỷ đơn đã thanh toán hay đã tới
  ngày nhận phòng / khởi hành - các thay đổi đó làm lệch số liệu doanh thu, lợi nhuận của kỳ đã chốt.
- Nhận hồ sơ khách vãng lai cần **số điện thoại và họ tên** đã khai tại quầy; sai tên trả lời như số không tồn
  tại, nên không dò được số nào đang có trong hệ thống.

## 6. Kiểm thử

- 400 test đơn vị (`./mvnw test '-Dtest=!BookingAppBeApplicationTests'`) và một test khởi động cả ứng dụng với
  MySQL thật, đều chạy trong GitLab CI.
- App Flutter: `flutter analyze` và toàn bộ test chạy trên GitHub Actions mỗi lần đẩy code.
- Bộ Postman (`scripts/run-postman.ps1`) chạy toàn bộ API từ đầu tới cuối, gồm các trường hợp bị từ chối.
