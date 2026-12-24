<#
.SYNOPSIS
    Tạo Secret booking-app-secrets (từ file .env) và ngrok-authtoken (từ NGROK_AUTHTOKEN trong .env
    hoặc %LOCALAPPDATA%\ngrok\ngrok.yml) trong namespace booking-dev.

.DESCRIPTION
    Khoá bí mật KHÔNG nằm trong Git, nên Argo CD không quản Secret này - nó chỉ quản
    những gì có trong k8s/. Chạy script một lần trước khi Argo CD đồng bộ lần đầu, và
    chạy lại mỗi khi đổi khoá (thêm -Force để ghi đè).

    Muốn đưa Secret vào Git một cách an toàn thì dùng Sealed Secrets hoặc SOPS; với đồ án
    thì tạo tay như thế này là đủ và trung thực hơn là commit khoá ra repo.

.EXAMPLE
    powershell -ExecutionPolicy Bypass -File .\k8s\create-secret.ps1
#>

[CmdletBinding()]
param(
    [string]$Namespace = 'booking-dev',
    [string]$EnvFile,
    [switch]$Force
)

$ErrorActionPreference = 'Stop'

$Root = Split-Path -Parent $PSScriptRoot
if (-not $EnvFile) { $EnvFile = Join-Path $Root '.env' }
if (-not (Test-Path $EnvFile)) { throw "Khong thay $EnvFile" }

# Đọc .env. Giá trị không in ra màn hình ở bất kỳ đâu trong script này.
$env2 = @{}
foreach ($line in Get-Content $EnvFile) {
    if ($line -match '^\s*#') { continue }
    if ($line -match '^\s*([A-Z0-9_]+)\s*=\s*(.*)$') { $env2[$Matches[1]] = $Matches[2].Trim() }
}

# Những khoá app thật sự cần. DB trong cụm là MySQL riêng của cụm, nên user/mật khẩu
# lấy giá trị cố định chứ không lấy từ .env (cái đó là của MySQL trên máy).
$literals = [ordered]@{
    SPRING_DATASOURCE_USERNAME = 'booking_user'
    SPRING_DATASOURCE_PASSWORD = 'booking_password'
    MYSQL_ROOT_PASSWORD        = 'root_password'
}

# Những khoá chép từ .env sang.
$fromEnv = @(
    'JWT_SIGNER_KEY',
    'GEMINI_API_KEY', 'ANTHROPIC_API_KEY', 'AI_PROVIDER', 'AI_API_KEY', 'AI_BASE_URL',
    'AI_ASSISTANT_MODEL', 'AI_FAST_MODEL',
    'VNPAY_TMN_CODE', 'VNPAY_SECRET_KEY',
    'MAIL_USERNAME', 'MAIL_PASSWORD', 'MAIL_FROM'
)

if ([string]::IsNullOrWhiteSpace($env2['JWT_SIGNER_KEY'])) {
    throw 'Thieu JWT_SIGNER_KEY trong .env'
}

$args2 = @('create', 'secret', 'generic', 'booking-app-secrets', '-n', $Namespace)
foreach ($k in $literals.Keys) { $args2 += "--from-literal=$k=$($literals[$k])" }
foreach ($k in $fromEnv) {
    $v = $env2[$k]
    if ($null -eq $v) { $v = '' }
    $args2 += "--from-literal=$k=$v"
}
# Dựng YAML rồi apply, để chạy lại cũng không lỗi "đã tồn tại".
$args2 += @('--dry-run=client', '-o', 'yaml')

# Tạo namespace nếu chưa có, theo kiểu không bao giờ in lỗi. "kubectl create namespace" in
# "AlreadyExists" ra stderr khi namespace đã có, và với ErrorActionPreference = Stop thì Windows
# PowerShell 5.1 coi mọi dòng stderr của lệnh ngoài là lỗi nghiêm trọng - 2>$null không cứu được.
kubectl create namespace $Namespace --dry-run=client -o yaml | kubectl apply -f - | Out-Null
if ($LASTEXITCODE -ne 0) { throw "Khong tao duoc namespace $Namespace" }

# Secret ngrok-authtoken cho pod ngrok (base/ngrok.yaml). Token lấy từ NGROK_AUTHTOKEN trong .env,
# không có thì từ file cấu hình của ngrok.exe trên máy (%LOCALAPPDATA%\ngrok\ngrok.yml). Làm trước
# booking-app-secrets vì nhánh dưới có thể "exit 0" sớm khi Secret đó đã tồn tại.
$ngrokToken = $env2['NGROK_AUTHTOKEN']
$ngrokYml = Join-Path $env:LOCALAPPDATA 'ngrok\ngrok.yml'
if ([string]::IsNullOrWhiteSpace($ngrokToken) -and (Test-Path $ngrokYml)) {
    foreach ($line in Get-Content $ngrokYml) {
        if ($line -match '^\s*authtoken:\s*"?([^"\s]+)"?') { $ngrokToken = $Matches[1]; break }
    }
}
$ngrokExisting = kubectl get secret ngrok-authtoken -n $Namespace --ignore-not-found -o name 2>$null
if ($ngrokExisting -and -not $Force) {
    Write-Host "Secret ngrok-authtoken da co. Them -Force de ghi de." -ForegroundColor Yellow
} elseif ([string]::IsNullOrWhiteSpace($ngrokToken)) {
    Write-Host "Khong tim thay authtoken ngrok (NGROK_AUTHTOKEN trong .env hoac $ngrokYml) - pod ngrok se khong chay." -ForegroundColor Yellow
} else {
    $ngrokYaml = kubectl create secret generic ngrok-authtoken -n $Namespace "--from-literal=NGROK_AUTHTOKEN=$ngrokToken" --dry-run=client -o yaml
    if ($LASTEXITCODE -ne 0) { throw 'kubectl create secret ngrok-authtoken that bai' }
    $ngrokYaml | kubectl apply -n $Namespace -f - | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'kubectl apply ngrok-authtoken that bai' }
    Write-Host "Da tao secret ngrok-authtoken trong namespace $Namespace" -ForegroundColor Green
}
$ngrokToken = $null

if (-not $Force) {
    $existing = kubectl get secret booking-app-secrets -n $Namespace --ignore-not-found -o name 2>$null
    if ($existing) {
        Write-Host "Secret da co trong namespace $Namespace. Them -Force de ghi de." -ForegroundColor Yellow
        exit 0
    }
}

$yaml = & kubectl @args2
if ($LASTEXITCODE -ne 0) { throw 'kubectl create secret that bai' }
$yaml | kubectl apply -n $Namespace -f - | Out-Null
if ($LASTEXITCODE -ne 0) { throw 'kubectl apply that bai' }

$count = $literals.Count + $fromEnv.Count
Write-Host "Da tao secret booking-app-secrets ($count khoa) trong namespace $Namespace" -ForegroundColor Green
$missing = $fromEnv | Where-Object { [string]::IsNullOrWhiteSpace($env2[$_]) }
if ($missing) {
    Write-Host ("  De trong (tinh nang tuong ung se tat): " + ($missing -join ', ')) -ForegroundColor DarkGray
}
