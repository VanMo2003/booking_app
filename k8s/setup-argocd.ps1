<#
.SYNOPSIS
    Nối Argo CD với project GitLab: quyền đọc repo, quyền kéo image, và Application.

.DESCRIPTION
    Dùng MỘT Deploy Token của GitLab (scope read_repository + read_registry) cho hai việc:
      1. Argo CD đọc repo private qua HTTPS          -> Secret "gitlab-repo" trong namespace argocd
      2. minikube kéo image từ registry private      -> Secret "gitlab-registry" trong booking-dev
    rồi apply Application với đúng địa chỉ repo.

    Token được hỏi trực tiếp từ bàn phím (không hiện trên màn hình), không ghi ra file nào và
    không nằm trong lịch sử lệnh. Chạy lại khi đổi token.

.PARAMETER Project
    Đường dẫn project trên GitLab, dạng "nhom/booking_app" - phần sau gitlab.com/ trong URL.

.EXAMPLE
    powershell -ExecutionPolicy Bypass -File .\k8s\setup-argocd.ps1 -Project ten-ban/booking_app
#>

[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [string]$Project,
    [string]$Branch = 'develop',
    [string]$Namespace = 'booking-dev'
)

$ErrorActionPreference = 'Stop'

$Project = $Project.Trim().Trim('/')
if ($Project -match '^https?://') { $Project = ($Project -replace '^https?://[^/]+/', '') -replace '\.git$', '' }
if ($Project -notmatch '^[\w.\-]+(/[\w.\-]+)+$') {
    throw "Project phai co dang nhom/ten, vi du: ten-ban/booking_app (nhan duoc: $Project)"
}
$repoUrl = "https://gitlab.com/$Project.git"
# Registry của GitLab luôn chữ thường.
$registry = 'registry.gitlab.com'

Write-Host "Project : $Project" -ForegroundColor Cyan
Write-Host "Repo    : $repoUrl" -ForegroundColor Cyan
Write-Host ''
Write-Host 'Nhap Deploy Token (GitLab > project > Settings > Repository > Deploy tokens).' -ForegroundColor Yellow
$user = Read-Host '  Username cua token (dang gitlab+deploy-token-123456)'
$secure = Read-Host '  Token (go xong bam Enter, man hinh khong hien gi)' -AsSecureString
$bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
try { $token = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($bstr) }
finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr) }
if ([string]::IsNullOrWhiteSpace($user) -or [string]::IsNullOrWhiteSpace($token)) {
    throw 'Thieu username hoac token'
}

function Invoke-Apply($yaml) {
    # Output nhieu dong cua mot lenh ngoai den day duoi dang MANG cac dong. Ep sang [string] thi
    # PowerShell noi mang bang dau cach, ca file YAML don thanh mot dong va kubectl bao
    # "mapping values are not allowed". Noi bang xuong dong cho ca mang lan chuoi -Raw.
    ($yaml -join "`n") | kubectl apply -f - | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'kubectl apply that bai' }
}

# --- 1. Argo CD đọc repo ---------------------------------------------------------------
Write-Host '1. Cho Argo CD quyen doc repo...' -ForegroundColor Cyan
# Gỡ khoá SSH của lần dựng trên GitHub nếu còn, để Argo CD không thử nhầm.
kubectl delete secret booking-app-repo -n argocd --ignore-not-found | Out-Null
Invoke-Apply (kubectl create secret generic gitlab-repo -n argocd `
        --from-literal=type=git `
        --from-literal=url=$repoUrl `
        --from-literal=username=$user `
        --from-literal=password=$token `
        --dry-run=client -o yaml)
kubectl label secret gitlab-repo -n argocd argocd.argoproj.io/secret-type=repository --overwrite | Out-Null

# --- 2. minikube kéo image ---------------------------------------------------------------
Write-Host '2. Cho minikube quyen keo image...' -ForegroundColor Cyan
# Tạo namespace nếu chưa có, theo kiểu không bao giờ in lỗi. "kubectl create namespace" in
# "AlreadyExists" ra stderr khi namespace đã có, và với ErrorActionPreference = Stop thì Windows
# PowerShell 5.1 coi mọi dòng stderr của lệnh ngoài là lỗi nghiêm trọng - 2>$null không cứu được.
kubectl create namespace $Namespace --dry-run=client -o yaml | kubectl apply -f - | Out-Null
if ($LASTEXITCODE -ne 0) { throw "Khong tao duoc namespace $Namespace" }
Invoke-Apply (kubectl create secret docker-registry gitlab-registry -n $Namespace `
        --docker-server=$registry `
        --docker-username=$user `
        --docker-password=$token `
        --dry-run=client -o yaml)

$token = $null

# --- 3. Application --------------------------------------------------------------------
Write-Host '3. Tao Application cho Argo CD...' -ForegroundColor Cyan
$template = Get-Content (Join-Path $PSScriptRoot 'argocd-application.yaml') -Raw
$rendered = $template.Replace('__REPO_URL__', $repoUrl).Replace('__BRANCH__', $Branch)
Invoke-Apply $rendered

Write-Host ''
Write-Host 'XONG. Theo doi Argo CD dong bo:' -ForegroundColor Green
Write-Host '  kubectl get applications -n argocd -w' -ForegroundColor Gray
