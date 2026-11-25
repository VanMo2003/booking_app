# Chạy toàn bộ bộ test Postman (postman/booking_app.postman_collection.json) bằng newman.
#
# Cần: backend đang chạy (docker compose, mvnw spring-boot:run hoặc cụm qua port-forward) và Node.js (có npx).
# Lần đầu npx tải newman về (bản ghim cố định bên dưới).
#
#   .\scripts\run-postman.ps1                                   # backend ở localhost:8080
#   .\scripts\run-postman.ps1 -BaseUrl http://localhost:18080/booking-app/api/v1
#   .\scripts\run-postman.ps1 -Folder "08 - Authorization & Negative Tests"
#
# Lưu ý:
# - Bộ test tạo tài khoản mới mỗi lần chạy (đuôi runSuffix) và tự dọn ở thư mục cuối, chạy lại liên tiếp được.
#   Đăng ký ẩn danh bị giới hạn theo địa chỉ (30 khách, 10 chủ khách sạn mỗi giờ) - khoảng ba lần chạy một giờ.
# - Admin đăng nhập bằng admin123 / admin123: backend phải được tạo admin với ADMIN_INITIAL_PASSWORD=admin123.
#   Đừng chạy bộ này vào một hệ thống thật đã đổi mật khẩu admin.
# - Các test AI cần khoá model (GEMINI_API_KEY...) ở backend; không có khoá thì những test đó đỏ, phần còn lại
#   vẫn có nghĩa.
# - Kết quả JUnit ghi ra target/postman-junit.xml.

param(
    [string]$BaseUrl = "http://localhost:8080/booking-app/api/v1",
    [string]$Folder = ""
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$collection = Join-Path $root "postman\booking_app.postman_collection.json"
$newman = "newman@6.2.1"

if (-not (Get-Command npx -ErrorAction SilentlyContinue)) {
    Write-Host "Không thấy npx. Cài Node.js (https://nodejs.org) rồi chạy lại." -ForegroundColor Red
    exit 1
}

try {
    $version = Invoke-RestMethod -Uri "$BaseUrl/version" -TimeoutSec 10
    Write-Host "Backend trả lời ở $BaseUrl (version: $($version.data))" -ForegroundColor Green
} catch {
    Write-Host "Không gọi được $BaseUrl/version - backend đã chạy chưa? ($($_.Exception.Message))" -ForegroundColor Red
    exit 1
}

New-Item -ItemType Directory -Force (Join-Path $root "target") | Out-Null
$arguments = @(
    "--yes", $newman, "run", $collection,
    "--env-var", "baseUrl=$BaseUrl",
    "--reporters", "cli,junit",
    "--reporter-junit-export", (Join-Path $root "target\postman-junit.xml")
)
if ($Folder -ne "") {
    $arguments += @("--folder", $Folder)
}

& npx @arguments
$code = $LASTEXITCODE
if ($code -eq 0) {
    Write-Host "Tất cả test Postman đều qua." -ForegroundColor Green
} else {
    Write-Host "Có test Postman đỏ (mã thoát $code). Xem bảng tóm tắt phía trên." -ForegroundColor Yellow
}
exit $code
